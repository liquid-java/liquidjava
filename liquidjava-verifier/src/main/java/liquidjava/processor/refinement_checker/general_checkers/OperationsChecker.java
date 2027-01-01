package liquidjava.processor.refinement_checker.general_checkers;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import liquidjava.diagnostics.errors.LJError;
import liquidjava.processor.context.RefinedFunction;
import liquidjava.processor.context.RefinedVariable;
import liquidjava.processor.context.Variable;
import liquidjava.processor.context.VariableInstance;
import liquidjava.processor.refinement_checker.TypeChecker;
import liquidjava.utils.GeneratedNames;
import liquidjava.utils.StaticConstants;
import liquidjava.utils.Utils;
import liquidjava.utils.constants.Formats;
import liquidjava.utils.constants.Keys;
import liquidjava.utils.constants.Ops;
import liquidjava.utils.constants.Types;
import liquidjava.rj_language.Predicate;
import liquidjava.rj_language.ast.BinaryExpression;
import liquidjava.rj_language.ast.Expression;
import liquidjava.rj_language.ast.UnaryExpression;
import org.apache.commons.lang3.NotImplementedException;
import spoon.reflect.code.BinaryOperatorKind;
import spoon.reflect.code.CtAssignment;
import spoon.reflect.code.CtConditional;
import spoon.reflect.code.CtBinaryOperator;
import spoon.reflect.code.CtExpression;
import spoon.reflect.code.CtFieldRead;
import spoon.reflect.code.CtFieldWrite;
import spoon.reflect.code.CtIf;
import spoon.reflect.code.CtInvocation;
import spoon.reflect.code.CtLiteral;
import spoon.reflect.code.CtLocalVariable;
import spoon.reflect.code.CtOperatorAssignment;
import spoon.reflect.code.CtReturn;
import spoon.reflect.code.CtUnaryOperator;
import spoon.reflect.code.CtVariableRead;
import spoon.reflect.code.CtVariableWrite;
import spoon.reflect.code.UnaryOperatorKind;
import spoon.reflect.declaration.CtAnnotation;
import spoon.reflect.declaration.CtElement;
import spoon.reflect.declaration.CtExecutable;
import spoon.reflect.declaration.CtType;
import spoon.reflect.declaration.ParentNotInitializedException;
import spoon.reflect.reference.CtTypeReference;
import spoon.reflect.reference.CtVariableReference;
import spoon.support.reflect.code.CtIfImpl;

/**
 * Auxiliar class for handling the type checking of Unary and Binary operations
 *
 * @author Catarina Gamboa
 */
public class OperationsChecker {

    private final TypeChecker rtc;

    public OperationsChecker(TypeChecker rtc) {
        this.rtc = rtc;
    }

    /**
     * Finds and adds refinement metadata to the binary operation
     *
     * @param <T>
     * @param operator
     */
    public <T> void getBinaryOpRefinements(CtBinaryOperator<T> operator) throws LJError {
        CtExpression<?> right = operator.getRightHandOperand();
        CtExpression<?> left = operator.getLeftHandOperand();
        Predicate oper;
        CtElement parent = operator.getParent();

        if (parent instanceof CtAnnotation)
            return; // Operations in annotations are not handled here

        if (hasUnresolvedType(operator)) {
            // an operand's type could not be resolved (e.g. its class is not on the classpath): the value of a
            // comparison or logical operation is an unknown boolean, and any other operation is left unrefined
            if (!isBooleanOperator(operator.getKind()))
                return;
            CtTypeReference<?> booleanType = operator.getFactory().Type().booleanPrimitiveType();
            putBooleanRefinement(operator, parent, createFreshValue(operator, booleanType, new Predicate()));
            return;
        }

        String type = operator.getType().getQualifiedName();
        if (type.equals("java.lang.String"))
            return;

        if (parent instanceof CtAssignment<?, ?>
                && ((CtAssignment<?, ?>) parent).getAssigned()instanceof CtVariableWrite<?> parentVar) {
            oper = getOperationRefinements(operator, parentVar, operator);

        } else if (isUntranslatable(operator)) {
            oper = createFreshValue(operator, new Predicate()); // null comparisons and instanceof: unknown value
        } else if (operatorFor(operator) == null) {
            oper = untranslatableOperation(operator);
        } else {
            Predicate varLeft = getOperationRefinements(operator, left);
            Predicate varRight = getOperationRefinements(operator, right);
            oper = Predicate.createOperation(varLeft, operatorFor(operator), varRight);
        }
        List<String> types = Arrays.asList(Types.IMPLEMENTED);
        if (type.contentEquals("boolean")) {
            putBooleanRefinement(operator, parent, oper);
        } else if (types.contains(type)) {
            operator.putMetadata(Keys.REFINEMENT, Predicate.createEquals(Predicate.createVar(Keys.WILDCARD), oper));
        } else {
            throw new NotImplementedException("Literal type not implemented");
        }
        // TODO ADD TYPES
    }

    private static void putBooleanRefinement(CtBinaryOperator<?> operator, CtElement parent, Predicate oper) {
        operator.putMetadata(Keys.REFINEMENT, oper);
        if (parent instanceof CtLocalVariable<?> || parent instanceof CtUnaryOperator<?>
                || parent instanceof CtReturn<?>)
            operator.putMetadata(Keys.REFINEMENT, Predicate.createEquals(Predicate.createVar(Keys.WILDCARD), oper));
    }

    /**
     * Whether the type of the operation, or of one of its operands (looking inside nested operations), could not be
     * resolved, in which case Spoon leaves it unset
     */
    private static boolean hasUnresolvedType(CtExpression<?> e) {
        if (e.getType() == null)
            return true;
        if (e instanceof CtBinaryOperator<?> binop)
            return hasUnresolvedType(binop.getLeftHandOperand()) || hasUnresolvedType(binop.getRightHandOperand());
        if (e instanceof CtUnaryOperator<?> unop)
            return hasUnresolvedType(unop.getOperand());
        return false;
    }

    private static boolean isBooleanOperator(BinaryOperatorKind kind) {
        return switch (kind) {
        case EQ, NE, LT, LE, GT, GE, AND, OR, INSTANCEOF -> true;
        default -> false;
        };
    }

    /**
     * Builds the refinement for a operator assignment. Java operator assignments such as {@code x += y} are modeled as
     * {@code x = x + y}; the returned predicate refines the assigned value as {@code _ == current(x) <op> rhs}.
     */
    public Predicate getOperatorAssignmentRefinement(String assignedName, CtOperatorAssignment<?, ?> assignment)
            throws LJError {
        String op = getOperatorFromKind(assignment.getKind());
        if (op == null) // x |= y, x <<= n, ...: no counterpart in the integer logic, so the new value is unknown
            return new Predicate();
        if (hasUnresolvedType(assignment.getAssignment())) // the right-hand side has an unknown type
            return new Predicate();
        Predicate left = getCurrentVariableValue(assignedName);
        Predicate right = getOperatorAssignmentRefinement(assignment.getAssignment());
        Predicate operation = Predicate.createOperation(left, op, right);
        return Predicate.createEquals(Predicate.createVar(Keys.WILDCARD), operation);
    }

    /**
     * Finds and adds refinement metadata to the unary operation
     *
     * @param <T>
     * @param operator
     */
    @SuppressWarnings({ "unchecked" })
    public <T> void getUnaryOpRefinements(CtUnaryOperator<T> operator) throws LJError {
        CtExpression<T> ex = (CtExpression<T>) operator.getOperand();
        if (operator.getKind() == UnaryOperatorKind.NEG && ex instanceof CtLiteral<?> literal
                && literal.getValue() instanceof Number) {
            Predicate operand = Predicate.createLit(literal.getValue().toString(), ex.getType().getQualifiedName());
            Predicate value = new Predicate(new UnaryExpression("-", operand.getExpression()));
            operator.putMetadata(Keys.REFINEMENT, Predicate.createEquals(Predicate.createVar(Keys.WILDCARD), value));
            return;
        }
        String name = null;
        Predicate all;
        if (ex instanceof CtVariableWrite<T> w) {
            name = w.getVariable().getSimpleName();
            if (w instanceof CtFieldWrite<?> fieldWrite)
                name = Utils.qualifyFieldName(fieldWrite.getVariable());
            all = getRefinementUnaryVariableWrite(ex, operator, w, name);
            Optional<VariableInstance> before = rtc.getContext().getLastVariableInstance(name);
            rtc.checkVariableRefinements(all, name, w.getType(), operator, w.getVariable().getDeclaration());
            recordIncrementValue(operator, name, before);
            return;

        } else if (ex instanceof CtVariableRead<T> var) {
            name = var.getVariable().getSimpleName();
            // If the variable is the same, the refinements need to be changed; a field read already names the value
            // of the field when it is read (see visitCtFieldRead), and the context has no variable by its simple name
            try {
                CtAssignment<?, ?> assign = operator.getParent(CtAssignment.class);
                if (assign != null && !(var instanceof CtFieldRead<?>)
                        && assign.getAssigned() instanceof CtVariableWrite<?>) {
                    CtVariableWrite<T> w = (CtVariableWrite<T>) assign.getAssigned();
                    String parentName = w.getVariable().getSimpleName();
                    if (name.equals(parentName)) {
                        all = getRefinementUnaryVariableWrite(ex, operator, w, name);
                        operator.putMetadata(Keys.REFINEMENT, all);
                        return;
                    }
                }
            } catch (ParentNotInitializedException e) {
                throw new RuntimeException("Parent not initialized");
            }
        }

        CtTypeReference<?> type = ex.getType();
        if (type == null) {
            // the operand's type could not be resolved: a negation is still boolean, anything else is unrefined
            if (operator.getKind() != UnaryOperatorKind.NOT)
                return;
            type = operator.getFactory().Type().booleanPrimitiveType();
        }
        Predicate metadata = rtc.getRefinement(ex);
        String newName = name != null ? String.format(Formats.INSTANCE, name, rtc.getContext().getCounter())
                : GeneratedNames.valueOf(ex, rtc.getContext().getCounter());
        Predicate newMeta = metadata.substituteVariable(Keys.WILDCARD, newName);

        Predicate unOp = getOperatorFromKind(operator.getKind(), operator);
        CtElement p = operator.getParent();
        Predicate opS = unOp.substituteVariable(Keys.WILDCARD, newName);
        all = p instanceof CtIf ? opS : Predicate.createEquals(Predicate.createVar(Keys.WILDCARD), opS);
        // TODO SEE IF () IN OPS IS NEEDED
        rtc.getContext().addInstanceToContext(newName, type, newMeta, operator);
        operator.putMetadata(Keys.REFINEMENT, all);
    }

    /**
     * Retrieves all the refinements for the Operation including the refinements of all operands for expressions without
     * a variable as parent
     *
     * @param operator
     * @param element
     *
     * @return String with the operation refinements
     */
    private Predicate getOperationRefinements(CtBinaryOperator<?> operator, CtExpression<?> element) throws LJError {
        return getOperationRefinements(operator, null, element);
    }

    /**
     * Retrieves all the refinements for the Operation including the refinements of all operands
     *
     * @param operator
     *            Binary Operator that started the operation
     * @param parentVar
     *            Parent of Binary Operator, usually a CtAssignment or CtLocalVariable
     * @param element
     *            CtExpression that represent an Binary Operation or one of the operands
     *
     * @return Predicate with the operation refinements
     */
    private Predicate getOperationRefinements(CtBinaryOperator<?> operator, CtVariableWrite<?> parentVar,
            CtExpression<?> element) throws LJError {
        if (element instanceof CtFieldRead<?> field) {
            if (field.getVariable().getSimpleName().equals("length")) {
                String name = GeneratedNames.valueOf(field, rtc.getContext().getCounter());
                rtc.getContext().addVarToContext(name, element.getType(),
                        rtc.getRefinement(element).substituteVariable(Keys.WILDCARD, name), field);
                return Predicate.createVar(name);
            }
        }

        if (element instanceof CtVariableRead<?> elemVar) {
            String elemName = elemVar.getVariable().getSimpleName();
            if (elemVar instanceof CtFieldRead<?> fieldRead)
                elemName = Utils.qualifyFieldName(fieldRead.getVariable());
            Predicate elemRef = rtc.getContext().getVariableRefinements(elemName);

            // Not a field of this class or of this object (e.g. an enum constant, a static constant or other.f): use
            // the value given by the field read refinement (e.g. Format.JPG), or an unconstrained fresh value
            if (elemVar instanceof CtFieldRead<?> fieldRead
                    && (elemRef == null || !Utils.accessesTrackedField(fieldRead)))
                return valueFromRefinement(elemVar, rtc.getRefinement(elemVar));

            String returnName = elemName;

            CtElement parent = operator.getParent();
            // No need for specific values
            if (parent != null && !(parent instanceof CtIfImpl)) {
                elemRef = rtc.getRefinement(elemVar);
                String newName = String.format(Formats.INSTANCE, elemName, rtc.getContext().getCounter());
                Predicate newElemRef = elemRef.substituteVariable(Keys.WILDCARD, newName);
                RefinedVariable newVi = rtc.getContext().addVarToContext(newName, elemVar.getType(), newElemRef,
                        elemVar);
                rtc.getContext().addInstanceVariable(newVi);
                returnName = newName;
            }

            Predicate e = elemRef.substituteVariable(Keys.WILDCARD, elemName);
            rtc.getContext().addVarToContext(elemName, elemVar.getType(), e, elemVar);
            return Predicate.createVar(returnName);
        } else if (element instanceof CtBinaryOperator<?> binop) {
            if (isUntranslatable(binop)) // null comparisons and instanceof: unknown boolean value
                return createFreshValue(binop, new Predicate());
            if (operatorFor(binop) == null)
                return untranslatableOperation(binop);
            Predicate right = getOperationRefinements(operator, parentVar, binop.getRightHandOperand());
            Predicate left = getOperationRefinements(operator, parentVar, binop.getLeftHandOperand());
            return Predicate.createOperation(left, operatorFor(binop), right);
        } else if (element instanceof CtUnaryOperator<?>) {
            Predicate a = (Predicate) element.getMetadata(Keys.REFINEMENT);
            a = a.substituteVariable(Keys.WILDCARD, "");
            String s = a.toString().replace("(", "").replace(")", "").replace("==", "").replace(" ", ""); // TODO
            // TODO: IMPROVE
            return new Predicate(String.format("(%s)", s), element);

        } else if (element instanceof CtLiteral<?> l) {
            if (l.getType().getQualifiedName().equals("java.lang.String") || l.getValue() == null) {
                // skip strings and null literals (not supported yet, carry no information)
                return new Predicate();
            }

            return Predicate.createLit(l.getValue(), element);

        } else if (element instanceof CtInvocation<?> inv) {
            CtExecutable<?> method = inv.getExecutable().getDeclaration();

            if (method == null)
                return getOperationRefinementFromExternalLib(inv);

            // Get function refinements with non_used variables
            String met = method.getParent(CtType.class).getQualifiedName(); // TODO check
            RefinedFunction fi = rtc.getContext().getFunction(method.getSimpleName(), met, inv.getArguments().size());
            if (fi == null)
                return getUnconstrainedInvocationVariable(inv);
            Predicate innerRefs = fi.getRenamedRefinements(rtc.getContext(), inv); // TODO REVIEW!!

            // Substitute _ by the variable that we send
            String newName = GeneratedNames.valueOf(inv, rtc.getContext().getCounter());
            innerRefs = innerRefs.substituteVariable(Keys.WILDCARD, newName);
            rtc.getContext().addVarToContext(newName, fi.getType(), innerRefs, inv);
            return new Predicate(newName, inv); // Return variable that represents the invocation
        }
        return rtc.getRefinement(element);
        // TODO Maybe add cases
    }

    /**
     * Creates a fresh variable with no information (refinement true) to represent the result of an invocation of a
     * method without refinements
     */
    private Predicate getUnconstrainedInvocationVariable(CtInvocation<?> inv) {
        String newName = GeneratedNames.valueOf(inv, rtc.getContext().getCounter());
        rtc.getContext().addVarToContext(newName, inv.getType(), new Predicate(), inv);
        return new Predicate(newName, inv);
    }

    private Predicate getOperationRefinementFromExternalLib(CtInvocation<?> inv) throws LJError {

        CtExpression<?> t = inv.getTarget();
        if (t instanceof CtVariableRead) {
            CtVariableReference<?> v = ((CtVariableRead<?>) t).getVariable();
            String c = v.getType().toString();
            String simpleName = inv.getExecutable().getSimpleName();

            // Find Function in Context
            int i = c.indexOf("<");
            String typeNotParametrized = (i > 0) ? c.substring(0, i) : c;
            String methodInClassName = typeNotParametrized + "." + simpleName;
            RefinedFunction fi = rtc.getContext().getFunction(methodInClassName, typeNotParametrized,
                    inv.getArguments().size());
            if (fi == null)
                return getUnconstrainedInvocationVariable(inv);
            Predicate innerRefs = fi.getRenamedRefinements(rtc.getContext(), inv); // TODO REVIEW!!

            // Substitute _ by the variable that we send
            String newName = GeneratedNames.valueOf(inv, rtc.getContext().getCounter());
            innerRefs = innerRefs.substituteVariable(Keys.WILDCARD, newName);

            // change this for the current instance
            RefinedVariable r = rtc.getContext().getVariableByName(v.getSimpleName());
            if (r instanceof Variable) {
                Optional<VariableInstance> ovi = ((Variable) r).getLastInstance();
                if (ovi.isPresent())
                    innerRefs = innerRefs.substituteVariable(Keys.THIS, ovi.get().getName());
            }

            rtc.getContext().addVarToContext(newName, fi.getType(), innerRefs, inv);
            return new Predicate(newName, inv); // Return variable that represents the invocation
        }
        return getUnconstrainedInvocationVariable(inv);
    }

    /** Null comparisons are not supported yet, and the logic has no types to test {@code instanceof} against. */
    private static boolean isUntranslatable(CtBinaryOperator<?> binop) {
        return binop.getKind() == BinaryOperatorKind.INSTANCEOF || hasNullOperand(binop);
    }

    private static boolean hasNullOperand(CtBinaryOperator<?> binop) {
        return isNullLiteral(binop.getLeftHandOperand()) || isNullLiteral(binop.getRightHandOperand());
    }

    private static boolean isNullLiteral(CtExpression<?> e) {
        return e instanceof CtLiteral<?> l && l.getValue() == null;
    }

    /**
     * Returns the latest symbolic value for a variable
     */
    private Predicate getCurrentVariableValue(String name) {
        Optional<VariableInstance> variableInstance = rtc.getContext().getLastVariableInstance(name);
        return Predicate.createVar(variableInstance.map(VariableInstance::getName).orElse(name));
    }

    /**
     * Converts a operator assignment into an arithmetic predicate operand
     */
    private Predicate getOperatorAssignmentRefinement(CtExpression<?> element) throws LJError {
        if (element instanceof CtFieldRead<?> fieldRead && !Utils.accessesTrackedField(fieldRead)) {
            return valueFromRefinement(element, rtc.getRefinement(element)); // a field of another object
        } else if (element instanceof CtVariableRead<?> variableRead) {
            String name = variableRead.getVariable().getSimpleName();
            if (variableRead instanceof CtFieldRead<?> fieldRead)
                name = Utils.qualifyFieldName(fieldRead.getVariable());
            return getCurrentVariableValue(name);
        } else if (element instanceof CtBinaryOperator<?> binaryOperator) {
            if (operatorFor(binaryOperator) == null)
                return untranslatableOperation(binaryOperator);
            Predicate left = getOperatorAssignmentRefinement(binaryOperator.getLeftHandOperand());
            Predicate right = getOperatorAssignmentRefinement(binaryOperator.getRightHandOperand());
            return Predicate.createOperation(left, operatorFor(binaryOperator), right);
        } else if (element instanceof CtConditional<?> conditional) {
            Predicate condition = getConditionRefinement(conditional.getCondition());
            Predicate thenExpression = getOperatorAssignmentRefinement(conditional.getThenExpression());
            Predicate elseExpression = getOperatorAssignmentRefinement(conditional.getElseExpression());
            return Predicate.createITE(condition, thenExpression, elseExpression);
        } else if (element instanceof CtLiteral<?> literal) {
            if (literal.getValue() == null)
                return new Predicate(); // null literals are not supported yet, carry no information
            return Predicate.createLit(literal.getValue(), element);
        } else if (element instanceof CtInvocation<?>) {
            VariableInstance invocationValue = (VariableInstance) element.getMetadata(Keys.TARGET);
            if (invocationValue != null)
                return Predicate.createVar(invocationValue.getName());
        }
        return valueFromRefinement(element, rtc.getRefinement(element));
    }

    private Predicate getConditionRefinement(CtExpression<Boolean> condition) throws LJError {
        Predicate refinement = rtc.getRefinement(condition);
        // a refinement with the wildcard constrains the condition's value, which is not the value itself
        if (refinement.getVariableNames().contains(Keys.WILDCARD))
            return valueFromRefinement(condition, refinement);
        return refinement;
    }

    private Optional<Predicate> unwrapWildcardEquality(Predicate refinement) {
        Expression expression = refinement.getExpression();
        if (expression instanceof BinaryExpression binaryExpression && Ops.EQ.equals(binaryExpression.getOperator())
                && Keys.WILDCARD.equals(binaryExpression.getFirstOperand().toString())) {
            return Optional.of(new Predicate(binaryExpression.getSecondOperand()));
        }
        return Optional.empty();
    }

    private Predicate valueFromRefinement(CtExpression<?> element, Predicate refinement) {
        if (refinement == null)
            return createFreshValue(element, new Predicate());

        Optional<Predicate> value = unwrapWildcardEquality(refinement);
        if (value.isPresent())
            return value.get();

        Expression expression = refinement.getExpression();
        boolean hasWildcard = refinement.getVariableNames().contains(Keys.WILDCARD);
        if (!hasWildcard && !expression.isBooleanExpression())
            return new Predicate(expression);

        Predicate constraint = hasWildcard ? refinement : new Predicate();
        return createFreshValue(element, constraint);
    }

    private Predicate createFreshValue(CtExpression<?> element, Predicate refinement) {
        return createFreshValue(element, element.getType(), refinement);
    }

    private Predicate createFreshValue(CtExpression<?> element, CtTypeReference<?> type, Predicate refinement) {
        String newName = GeneratedNames.valueOf(element, rtc.getContext().getCounter());
        Predicate freshRefinement = refinement.substituteVariable(Keys.WILDCARD, newName);
        rtc.getContext().addVarToContext(newName, type, freshRefinement, element);
        return Predicate.createVar(newName);
    }

    /**
     * The value of an increment or decrement used as an expression: {@code f++} and {@code f--} have the value of
     * {@code f} before the change, {@code ++f} and {@code --f} the value after it
     */
    private void recordIncrementValue(CtUnaryOperator<?> operator, String name, Optional<VariableInstance> before) {
        UnaryOperatorKind kind = operator.getKind();
        boolean postfix = kind == UnaryOperatorKind.POSTINC || kind == UnaryOperatorKind.POSTDEC;
        boolean prefix = kind == UnaryOperatorKind.PREINC || kind == UnaryOperatorKind.PREDEC;
        if (!postfix && !prefix)
            return;
        Optional<VariableInstance> value = postfix ? before : rtc.getContext().getLastVariableInstance(name);
        value.ifPresent(instance -> operator.putMetadata(Keys.REFINEMENT,
                Predicate.createEquals(Predicate.createVar(Keys.WILDCARD), Predicate.createVar(instance.getName()))));
    }

    /**
     * Retrieves the refinements for the variable write inside unary operation
     *
     * @param <T>
     * @param ex
     * @param operator
     * @param w
     * @param name
     *
     * @return String with the refinements
     */
    private <T> Predicate getRefinementUnaryVariableWrite(CtExpression<T> ex, CtUnaryOperator<T> operator,
            CtVariableWrite<T> w, String name) throws LJError {
        if (w instanceof CtFieldWrite<?> write && !Utils.accessesTrackedField(write)) {
            // the old value of another object's field is the value given to the field before the write
            String old = rtc.getContext().getLastVariableInstance(name).map(VariableInstance::getName).orElse(name);
            Predicate c = getOperatorFromKind(operator.getKind(), ex).substituteVariable(Keys.WILDCARD, old);
            return Predicate.createEquals(Predicate.createVar(Keys.WILDCARD), c);
        }
        String newName = String.format(Formats.INSTANCE, name, rtc.getContext().getCounter());

        Predicate metadada = rtc.getContext().getVariableRefinements(name);
        metadada = metadada.substituteVariable(Keys.WILDCARD, newName);
        metadada = metadada.substituteVariable(name, newName);

        Predicate c = getOperatorFromKind(operator.getKind(), ex).substituteVariable(Keys.WILDCARD, newName);

        rtc.getContext().addVarToContext(newName, w.getType(), metadada, w);
        return Predicate.createEquals(Predicate.createVar(Keys.WILDCARD), c);
    }

    // ############################### Operations Auxiliaries
    // ##########################################

    /**
     * The logic's operator for a binary operation, or {@code null} when it has none. On booleans the non-short-circuit
     * {@code &}, {@code |} and {@code ^} are exactly and, or and not-equal; on integers the bitwise and shift operators
     * have no counterpart in the linear integer logic.
     */
    private String operatorFor(CtBinaryOperator<?> op) {
        String o = getOperatorFromKind(op.getKind());
        if (o != null || op.getType() == null || !"boolean".equals(op.getType().unbox().getSimpleName()))
            return o;
        return switch (op.getKind()) {
        case BITAND -> Ops.AND;
        case BITOR -> Ops.OR;
        case BITXOR -> Ops.NEQ;
        default -> null;
        };
    }

    /**
     * A bitwise or shift operation on integers: a compile-time constant expression (e.g.
     * {@code ZipFile.OPEN_READ | ZipFile.OPEN_DELETE}) is folded to its value; anything else is an unconstrained value
     * of its type, so a refinement that depends on it is reported as not provable instead of crashing (#350).
     */
    private Predicate untranslatableOperation(CtBinaryOperator<?> op) {
        Predicate literal = StaticConstants.asLiteralPredicate(StaticConstants.foldIntegral(op));
        return literal != null ? literal : createFreshValue(op, new Predicate());
    }

    /**
     * Get the String value of the operator from the enum
     *
     * @param kind
     *
     * @return operator string
     */
    private String getOperatorFromKind(BinaryOperatorKind kind) {
        return switch (kind) {
        case PLUS -> Ops.PLUS;
        case MINUS -> Ops.MINUS;
        case MUL -> Ops.MUL;
        case DIV -> Ops.DIV;
        case MOD -> Ops.MOD;
        case AND -> Ops.AND;
        case OR -> Ops.OR;
        case EQ -> Ops.EQ;
        case NE -> Ops.NEQ;
        case GE -> Ops.GE;
        case GT -> Ops.GT;
        case LE -> Ops.LE;
        case LT -> Ops.LT;
        default -> null;
        };
    }

    private Predicate getOperatorFromKind(UnaryOperatorKind kind, CtElement elem) throws LJError {
        String ret = switch (kind) {
        case POSTINC, PREINC -> Keys.WILDCARD + " + 1";
        case POSTDEC, PREDEC -> Keys.WILDCARD + " - 1";
        case COMPL -> "(32 & " + Keys.WILDCARD + ")";
        case NOT -> "!" + Keys.WILDCARD;
        case POS -> "0 + " + Keys.WILDCARD;
        case NEG -> "-" + Keys.WILDCARD;
        };
        return new Predicate(ret, elem);
    };
}
