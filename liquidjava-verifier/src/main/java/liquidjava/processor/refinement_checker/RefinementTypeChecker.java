package liquidjava.processor.refinement_checker;

import java.lang.annotation.Annotation;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;

import liquidjava.diagnostics.Diagnostics;
import liquidjava.diagnostics.errors.LJError;
import liquidjava.diagnostics.errors.RefinementError;
import liquidjava.processor.context.*;
import liquidjava.processor.refinement_checker.general_checkers.MethodsFunctionsChecker;
import liquidjava.processor.refinement_checker.general_checkers.OperationsChecker;
import liquidjava.processor.refinement_checker.object_checkers.AuxStateHandler;
import liquidjava.rj_language.BuiltinFunctionPredicate;
import liquidjava.rj_language.Predicate;
import liquidjava.rj_language.ast.Enum;
import liquidjava.rj_language.ast.formatter.FieldDisplayNames;
import liquidjava.utils.GeneratedNames;
import liquidjava.utils.StaticConstants;
import liquidjava.utils.Utils;
import liquidjava.utils.constants.Formats;
import liquidjava.utils.constants.Keys;
import liquidjava.utils.constants.Types;

import org.apache.commons.lang3.NotImplementedException;
import spoon.reflect.code.CaseKind;
import spoon.reflect.code.CtArrayRead;
import spoon.reflect.code.CtAbstractInvocation;
import spoon.reflect.code.CtAbstractSwitch;
import spoon.reflect.code.CtArrayWrite;
import spoon.reflect.code.CtAssignment;
import spoon.reflect.code.CtBinaryOperator;
import spoon.reflect.code.CtBlock;
import spoon.reflect.code.CtBreak;
import spoon.reflect.code.CtCFlowBreak;
import spoon.reflect.code.CtCase;
import spoon.reflect.code.CtCatchVariable;
import spoon.reflect.code.CtConditional;
import spoon.reflect.code.CtContinue;
import spoon.reflect.code.CtDo;
import spoon.reflect.code.CtConstructorCall;
import spoon.reflect.code.CtExpression;
import spoon.reflect.code.CtFieldAccess;
import spoon.reflect.code.CtFieldRead;
import spoon.reflect.code.CtFieldWrite;
import spoon.reflect.code.CtFor;
import spoon.reflect.code.CtForEach;
import spoon.reflect.code.CtIf;
import spoon.reflect.code.CtLabelledFlowBreak;
import spoon.reflect.code.CtInvocation;
import spoon.reflect.code.CtLambda;
import spoon.reflect.code.CtLiteral;
import spoon.reflect.code.CtLocalVariable;
import spoon.reflect.code.CtLoop;
import spoon.reflect.code.CtNewArray;
import spoon.reflect.code.CtNewClass;
import spoon.reflect.code.CtOperatorAssignment;
import spoon.reflect.code.CtPattern;
import spoon.reflect.code.CtReturn;
import spoon.reflect.code.CtStatement;
import spoon.reflect.code.CtSuperAccess;
import spoon.reflect.code.CtSwitch;
import spoon.reflect.code.CtSwitchExpression;
import spoon.reflect.code.CtThisAccess;
import spoon.reflect.code.CtThrow;
import spoon.reflect.code.CtTry;
import spoon.reflect.code.CtTryWithResource;
import spoon.reflect.code.CtUnaryOperator;
import spoon.reflect.code.CtVariableAccess;
import spoon.reflect.code.CtVariableRead;
import spoon.reflect.code.CtVariableWrite;
import spoon.reflect.code.CtWhile;
import spoon.reflect.code.CtYieldStatement;
import spoon.reflect.declaration.*;
import spoon.reflect.factory.Factory;
import spoon.reflect.reference.CtFieldReference;
import spoon.reflect.reference.CtTypeReference;
import spoon.reflect.reference.CtVariableReference;
import spoon.reflect.visitor.filter.TypeFilter;
import spoon.support.reflect.code.CtVariableWriteImpl;

public class RefinementTypeChecker extends TypeChecker {
    // This class should do the following:
    // 1. Keep track of the context variable types
    // 2. Do type checking and inference

    // Auxiliary TypeCheckers
    OperationsChecker otc;
    MethodsFunctionsChecker mfc;
    TryChecker tryChecker;
    Diagnostics diagnostics = Diagnostics.getInstance();
    ContextHistory contextHistory = ContextHistory.getInstance();
    // the metadata that checking an element puts on it
    private static final List<String> CHECK_METADATA = List.of(Keys.REFINEMENT, Keys.TARGET, Keys.RECEIVER,
            Keys.RETURN_VAR_NAME, Keys.STATE_CHANGE, Keys.CALL_RESULT);
    // the loops being checked, innermost first
    private final Deque<LoopTypestates> loops = new ArrayDeque<>();
    // the invariants inferred for the loops being checked
    private final Map<CtLoop, LoopInvariants> invariants = new IdentityHashMap<>();
    // the invariants inferred at the last visit of each loop nested in the loops being checked, from which its next
    // visit starts: each check of a body starts from no more facts than the one before (fewer invariants, more
    // typestates, more statements skipped), so a nested loop cannot have more invariants than at its last visit. A
    // check that starts from more facts (skipping fewer statements, or a loop starting over) forgets those nested in it
    private final Map<CtLoop, Set<String>> lastInferred = new IdentityHashMap<>();

    public RefinementTypeChecker(Context context, Factory factory) {
        super(context, factory);
        otc = new OperationsChecker(this);
        mfc = new MethodsFunctionsChecker(this);
        tryChecker = new TryChecker(this, context, vcChecker, factory);
    }

    // --------------------- Visitors -----------------------------------

    @Override
    public <T> void visitCtClass(CtClass<T> ctClass) {
        Context.ClassScope scope = context.enterClassScope();
        try {
            super.visitCtClass(ctClass);
        } catch (LJError e) {
            diagnostics.add(e);
        } finally {
            context.exitClassScope(scope);
        }
    }

    @Override
    public <T> void visitCtInterface(CtInterface<T> intrface) {
        // System.out.println("CT INTERFACE: " +intrface.getSimpleName());
        if (getExternalRefinement(intrface).isPresent()) {
            return;
        }
        try {
            super.visitCtInterface(intrface);
        } catch (LJError e) {
            diagnostics.add(e);
        }
    }

    @Override
    public <A extends Annotation> void visitCtAnnotationType(CtAnnotationType<A> annotationType) {
        super.visitCtAnnotationType(annotationType);
    }

    @Override
    public <T> void visitCtConstructor(CtConstructor<T> constructor) {
        context.clearInstanceVariables();
        context.enterContext();
        context.restoreInstanceVariables();
        mfc.loadFunctionInfo(constructor);
        snapshotWrittenParameters(constructor);
        snapshotFields(constructor);
        try {
            super.visitCtConstructor(constructor);
        } catch (LJError e) {
            diagnostics.add(e);
        }
        contextHistory.saveContext(constructor, context);
        context.exitContext();
        vcChecker.clearPathVariables();
    }

    public <R> void visitCtMethod(CtMethod<R> method) {
        context.clearInstanceVariables();
        context.enterContext();
        context.restoreInstanceVariables();
        mfc.loadFunctionInfo(method);
        snapshotWrittenParameters(method);
        snapshotFields(method);
        try {
            super.visitCtMethod(method);
        } catch (LJError e) {
            diagnostics.add(e);
        }
        contextHistory.saveContext(method, context);
        context.exitContext();
        vcChecker.clearPathVariables();
    }

    /**
     * Gives each parameter that the executable writes an instance for its value on entry. What is known about that
     * value (e.g. {@code x == y} after {@code int x = y}) then names the instance, and still holds after {@code y} is
     * written: a variable's name stands for its last instance.
     */
    private void snapshotWrittenParameters(CtExecutable<?> executable) {
        Set<CtVariable<?>> written = new HashSet<>();
        for (CtVariableWrite<?> write : executable
                .getElements(new TypeFilter<CtVariableWrite<?>>(CtVariableWrite.class)))
            written.add(write.getVariable().getDeclaration());
        for (CtParameter<?> parameter : executable.getParameters()) {
            String name = parameter.getSimpleName();
            if (!written.contains(parameter) || !(context.getVariableByName(name)instanceof Variable variable))
                continue;
            String instanceName = String.format(Formats.INSTANCE, name, context.getCounter());
            context.addInstanceToContext(instanceName, variable.getType(),
                    variable.getMainRefinement().substituteVariable(name, instanceName), parameter);
            context.addRefinementInstanceToVariable(name, instanceName);
        }
    }

    /**
     * Gives each field of this object that has no instance yet one for its value on entry, as for written parameters: a
     * read of the field names its value at that point, which later writes, calls and loops do not change.
     */
    private void snapshotFields(CtExecutable<?> executable) {
        for (RefinedVariable rv : context.getCtxVars())
            if (isField(rv.getName()) && rv instanceof Variable variable && variable.getLastInstance().isEmpty())
                forgetChanges(rv.getName(), new Predicate(), executable);
    }

    @Override
    public <T> void visitCtLocalVariable(CtLocalVariable<T> localVariable) {
        super.visitCtLocalVariable(localVariable);
        // only declaration, no assignment
        if (localVariable.getAssignment() == null) {
            declareWithoutValue(localVariable);
        } else {
            String varName = localVariable.getSimpleName();
            CtExpression<?> e = localVariable.getAssignment();

            Predicate refinementFound = getRefinement(e);
            if (refinementFound == null) {
                refinementFound = new Predicate();
            }
            context.addVarToContext(varName, localVariable.getType(), new Predicate(), e);
            checkVariableRefinements(refinementFound, varName, localVariable.getType(), localVariable, localVariable);
            AuxStateHandler.addStateRefinements(this, varName, e);
            recordReturnedValue(varName, e);
        }
    }

    /** Adds a local variable to the context with only its declared refinement */
    private void declareWithoutValue(CtLocalVariable<?> localVariable) {
        Optional<Predicate> a = getRefinementFromAnnotation(localVariable);
        RefinedVariable v = context.addVarToContext(localVariable.getSimpleName(), localVariable.getType(),
                a.orElse(new Predicate()), localVariable);
        getMessageFromAnnotation(localVariable).ifPresent(v::setMessage);
    }

    /** Records on the new instance of a local variable the call whose value it was assigned, if any */
    private void recordReturnedValue(String name, CtExpression<?> value) {
        if (value != null && value.getMetadata(Keys.CALL_RESULT)instanceof CallResult result)
            context.getLastVariableInstance(name).ifPresent(instance -> instance.setReturnedBy(result));
    }

    @Override
    public <T> void visitCtCatchVariable(CtCatchVariable<T> catchVariable) {
        super.visitCtCatchVariable(catchVariable);
        // like a method parameter, the caught object is a new variable with unknown state; Java forbids it to share a
        // name with a local in scope, so a variable with the same name in the context is an out-of-scope local
        context.removeVarFromContext(catchVariable.getSimpleName());
        context.addVarToContext(catchVariable.getSimpleName(), catchVariable.getType(), new Predicate(), catchVariable);
        // an instance lets refinements that refer to it outlive the catch block
        String instanceName = String.format(Formats.INSTANCE, catchVariable.getSimpleName(), context.getCounter());
        context.addInstanceToContext(instanceName, catchVariable.getType(), new Predicate(), catchVariable);
        context.addRefinementInstanceToVariable(catchVariable.getSimpleName(), instanceName);
    }

    @Override
    public <T> void visitCtNewArray(CtNewArray<T> newArray) {
        super.visitCtNewArray(newArray);
        List<CtExpression<Integer>> l = newArray.getDimensionExpressions();
        if (l.isEmpty()) {
            // an array initializer ({...}) has no size expression: its length is the number of elements
            String length = String.valueOf(newArray.getElements().size());
            newArray.putMetadata(Keys.REFINEMENT, Predicate.createEquals(
                    BuiltinFunctionPredicate.length(Keys.WILDCARD, newArray), Predicate.createLit(length, Types.INT)));
            return;
        }
        // the length is the first dimension: inner arrays are not modelled, nothing is known about their lengths
        CtExpression<Integer> outerDimension = l.get(0);
        Predicate c = getExpressionRefinements(outerDimension);
        String name = GeneratedNames.of(GeneratedNames.ARRAY_LENGTH, context.getCounter());
        if (c.getVariableNames().contains(Keys.WILDCARD)) {
            c = c.substituteVariable(Keys.WILDCARD, name);
        } else {
            c = Predicate.createEquals(Predicate.createVar(name), c);
        }
        context.addVarToContext(name, factory.Type().INTEGER_PRIMITIVE, c, outerDimension);
        newArray.putMetadata(Keys.REFINEMENT, Predicate
                .createEquals(BuiltinFunctionPredicate.length(Keys.WILDCARD, newArray), Predicate.createVar(name)));
    }

    @Override
    public <T> void visitCtThisAccess(CtThisAccess<T> thisAccess) {
        super.visitCtThisAccess(thisAccess);
        CtType<?> c = thisAccess.getParent(CtType.class);
        if (c == null)
            return;
        String s = c.getSimpleName();
        if (thisAccess.getParent() instanceof CtReturn) {
            String thisName = String.format(Formats.THIS, s);
            thisAccess.putMetadata(Keys.REFINEMENT,
                    Predicate.createEquals(Predicate.createVar(Keys.WILDCARD), Predicate.createVar(thisName)));
        }
    }

    @Override
    public <T, A extends T> void visitCtAssignment(CtAssignment<T, A> assignment) throws LJError {
        super.visitCtAssignment(assignment);
        visitAssignment(assignment);
    }

    @Override
    public <T, A extends T> void visitCtOperatorAssignment(CtOperatorAssignment<T, A> assignment) throws LJError {
        super.visitCtOperatorAssignment(assignment);
        visitAssignment(assignment);
    }

    /**
     * Handles simple and operator assignments after Spoon has visited their children
     */
    @SuppressWarnings("unchecked")
    private <T, A extends T> void visitAssignment(CtAssignment<T, A> assignment) throws LJError {
        CtExpression<T> ex = assignment.getAssigned();

        if (ex instanceof CtVariableWriteImpl) {
            CtVariableReference<?> var = ((CtVariableAccess<?>) ex).getVariable();
            CtVariable<T> varDecl = (CtVariable<T>) var.getDeclaration();
            String name = var.getSimpleName();
            checkAssignment(name, varDecl.getType(), ex, assignment.getAssignment(), assignment, varDecl);
            if (varDecl instanceof CtLocalVariable<?> && !(assignment instanceof CtOperatorAssignment<?, ?>))
                recordReturnedValue(name, assignment.getAssignment());

        } else if (ex instanceof CtFieldWrite<?> fw) {
            CtFieldReference<?> cr = fw.getVariable();
            CtField<?> f = fw.getVariable().getDeclaration();
            String updatedVarName = Utils.qualifyFieldName(cr);
            forgetFieldOfOtherObject(ex, assignment, true);
            // a field declared outside the analyzed sources (e.g. a library field) has no declared refinement: the
            // write stands in for its declaration
            checkAssignment(updatedVarName, cr.getType(), ex, assignment.getAssignment(), assignment,
                    f != null ? f : assignment);

            // corresponding ghost function update, for fields declared in the analyzed sources
            if (f != null && fw.getVariable().getType().toString().equals("int")) {
                AuxStateHandler.updateGhostField(fw, this);
            }
            // record before forgetting: forgetting a field of another object adds a fresh unconstrained
            // instance, and the assignment's value would then be read as that instance instead of the assigned value
            recordAssignmentValue(assignment, ex);
            forgetFieldOfOtherObject(ex, assignment, false);
        } else {
            return;
        }
        if (!(ex instanceof CtFieldWrite<?>))
            recordAssignmentValue(assignment, ex);
    }

    /**
     * The value of an assignment expression is the value given to the variable it writes ({@code (k = n)} is {@code n},
     * and {@code k} holds it too), so an assignment used as an operand ({@code (k = n) > 0}) is read as that value
     * instead of as an unrefined boolean
     */
    private void recordAssignmentValue(CtAssignment<?, ?> assignment, CtExpression<?> written) {
        String name;
        if (written instanceof CtFieldWrite<?> fieldWrite)
            name = Utils.qualifyFieldName(fieldWrite.getVariable());
        else if (written instanceof CtVariableAccess<?> access)
            name = access.getVariable().getSimpleName();
        else
            return;
        context.getLastVariableInstance(name).ifPresent(instance -> assignment.putMetadata(Keys.REFINEMENT,
                Predicate.createEquals(Predicate.createVar(Keys.WILDCARD), Predicate.createVar(instance.getName()))));
    }

    /**
     * Before and after a write to the field of another object ({@code other.f = v}, {@code other.f++}), forgets the
     * value of the field of this object with the same name: the old value of {@code other.f} is not that of
     * {@code this.f}, and {@code other} may be {@code this}, so after the write {@code this.f} may be either value
     */
    private void forgetFieldOfOtherObject(CtExpression<?> written, CtElement element, boolean before) {
        if (!(written instanceof CtFieldWrite<?> write) || Utils.accessesTrackedField(write))
            return;
        String name = Utils.qualifyFieldName(write.getVariable());
        forgetChanges(name, new Predicate(), element);
        // before the write, the value stands for the old value of the other object's field, and is named after it
        if (before)
            Utils.untrackedWriteReceiver(element).ifPresent(receiver -> context.getLastVariableInstance(name)
                    .ifPresent(old -> FieldDisplayNames.recordWriteReceiver(old.getName(), receiver)));
    }

    @Override
    public <T> void visitCtArrayRead(CtArrayRead<T> arrayRead) {
        super.visitCtArrayRead(arrayRead);
        String name = String.format(Formats.INSTANCE, "arrayAccess", context.getCounter());
        context.addVarToContext(name, arrayRead.getType(), new Predicate(), arrayRead);
        arrayRead.putMetadata(Keys.REFINEMENT, Predicate.createVar(name));
        // TODO predicate for now is always TRUE
    }

    @Override
    public <T> void visitCtLiteral(CtLiteral<T> lit) {
        List<String> types = Arrays.asList(Types.IMPLEMENTED);
        String type = lit.getType().getQualifiedName();
        if (types.contains(type)) {
            lit.putMetadata(Keys.REFINEMENT, Predicate.createEquals(Predicate.createVar(Keys.WILDCARD),
                    Predicate.createLit(lit.getValue().toString(), type)));

        } else if (lit.getType().getQualifiedName().equals("java.lang.String")) {
            // Only taking care of strings inside refinements
        } else if (type.equals(Types.NULL)) {
            // Skip null literals
        } else {
            throw new NotImplementedException(
                    String.format("Literal of type %s not implemented:", lit.getType().getQualifiedName()));
        }
    }

    @Override
    public <T> void visitCtField(CtField<T> f) {
        super.visitCtField(f);
        Optional<Predicate> c = getRefinementFromAnnotation(f);
        String name = Utils.qualifyFieldName(f.getReference());
        Predicate ret = new Predicate();
        if (c.isPresent()) {
            ret = c.get().substituteVariable(Keys.WILDCARD, name).substituteVariable(f.getSimpleName(), name);
        }
        RefinedVariable v = context.addVarToContext(name, f.getType(), ret, f);
        if (f.getAssignment() != null) {
            Predicate refinement = getRefinement(f.getAssignment());
            checkVariableRefinements(refinement != null ? refinement : new Predicate(), name, f.getType(), f, f);
            AuxStateHandler.addStateRefinements(this, name, f.getAssignment());
        }
        getMessageFromAnnotation(f).ifPresent(v::setMessage);
        if (v instanceof Variable) {
            ((Variable) v).setLocation("this");
        }
    }

    @Override
    public <T> void visitCtFieldRead(CtFieldRead<T> fieldRead) {
        String fieldName = fieldRead.getVariable().getSimpleName();
        // fields live in the context under their qualified name only: a variable with the field's simple name is an
        // unrelated local, the tracked value is that of this object, not of another one. The read names the current
        // instance, as a read of a local does, so later writes to the field do not change the value read
        if (Utils.accessesTrackedField(fieldRead)
                && context.hasVariable(Utils.qualifyFieldName(fieldRead.getVariable()))) {
            getPutVariableMetadata(fieldRead, Utils.qualifyFieldName(fieldRead.getVariable()));

        } else if (fieldRead.getVariable().getSimpleName().equals("length")) {
            String targetName = fieldRead.getTarget().toString();
            fieldRead.putMetadata(Keys.REFINEMENT, Predicate.createEquals(Predicate.createVar(Keys.WILDCARD),
                    BuiltinFunctionPredicate.length(targetName, fieldRead)));
        } else if (fieldRead.getVariable().getDeclaringType() != null
                && fieldRead.getVariable().getDeclaringType().getDeclaration() instanceof CtEnum) {
            // only enums declared in the analyzed sources can be translated to SMT
            String target = fieldRead.getVariable().getDeclaringType().getSimpleName();
            String enumLiteral = String.format(Formats.ENUM, target, fieldName);
            fieldRead.putMetadata(Keys.REFINEMENT,
                    Predicate.createEquals(Predicate.createVar(Keys.WILDCARD), Predicate.createVar(enumLiteral)));
        } else if (tryStaticFinalConstantRefinement(fieldRead)) {
            // refinement metadata set by helper
        } else if (fieldRead.getVariable().getDeclaration() != null) {
            Predicate declared = getRefinementFromAnnotation(fieldRead.getVariable().getDeclaration())
                    .orElseGet(Predicate::new);
            fieldRead.putMetadata(Keys.REFINEMENT, declared.substituteVariable(fieldName, Keys.WILDCARD));
        } else {
            fieldRead.putMetadata(Keys.REFINEMENT, new Predicate());
            // TODO DO WE WANT THIS OR TO SHOW ERROR MESSAGE?
        }
        super.visitCtFieldRead(fieldRead);
    }

    /** Resolve a {@code static final} primitive/String constant to {@code #wild == Type.CONST}. */
    private <T> boolean tryStaticFinalConstantRefinement(CtFieldRead<T> fieldRead) {
        Predicate literal = StaticConstants.asLiteralPredicate(StaticConstants.resolve(fieldRead.getVariable()));
        if (literal == null)
            return false;
        Enum constant = new Enum(fieldRead.getVariable().getDeclaringType().getSimpleName(),
                fieldRead.getVariable().getSimpleName());
        constant.setResolvedLiteral(literal.getExpression());
        fieldRead.putMetadata(Keys.REFINEMENT,
                Predicate.createEquals(Predicate.createVar(Keys.WILDCARD), new Predicate(constant)));
        return true;
    }

    @Override
    public <T> void visitCtVariableRead(CtVariableRead<T> variableRead) {
        super.visitCtVariableRead(variableRead);
        CtVariable<T> varDecl = variableRead.getVariable().getDeclaration();
        // Some CtVariableRead forms have no resolvable declaration (e.g. accesses to symbols outside the
        // model); with no name there is no context entry to attach, so leave the metadata as-is.
        if (varDecl == null)
            return;
        getPutVariableMetadata(variableRead, varDecl.getSimpleName());
    }

    /**
     * Visitor for binary operations Adds metadata to the binary operations from the operands
     */
    @Override
    public <T> void visitCtBinaryOperator(CtBinaryOperator<T> operator) {
        super.visitCtBinaryOperator(operator);
        otc.getBinaryOpRefinements(operator);
    }

    @Override
    public <T> void visitCtUnaryOperator(CtUnaryOperator<T> operator) {
        super.visitCtUnaryOperator(operator);
        forgetFieldOfOtherObject(operator.getOperand(), operator, true);
        otc.getUnaryOpRefinements(operator);
        forgetFieldOfOtherObject(operator.getOperand(), operator, false);
    }

    public <R> void visitCtInvocation(CtInvocation<R> invocation) {
        super.visitCtInvocation(invocation);
        mfc.getInvocationRefinements(invocation);
    }

    @Override
    public <R> void visitCtReturn(CtReturn<R> ret) {
        super.visitCtReturn(ret);
        mfc.getReturnRefinements(ret);
    }

    @Override
    public <T> void visitCtLambda(CtLambda<T> lambda) {
        Context.DeferredScope scope = context.enterDeferredScope();
        List<RefinedVariable> pathVariables = vcChecker.getPathVariables();
        try {
            // Only facts about immutable primitive captures survive until an unknown later invocation.
            Set<String> immutableNames = immutableLambdaCaptureNames(lambda);
            vcChecker
                    .replacePathVariables(pathVariables.stream()
                            .filter(path -> path.getRefinement().getVariableNames().stream()
                                    .allMatch(name -> name.equals(path.getName()) || immutableNames.contains(name)))
                            .toList());
            havocLambdaCaptures(lambda);
            for (CtParameter<?> parameter : lambda.getParameters()) {
                Predicate declared = getRefinementFromAnnotation(parameter).orElseGet(Predicate::new)
                        .substituteVariable(Keys.WILDCARD, parameter.getSimpleName());
                context.addVarToContext(parameter.getSimpleName(), parameter.getType(), declared, parameter);
            }
            super.visitCtLambda(lambda);
        } catch (LJError e) {
            diagnostics.add(e);
        } finally {
            context.exitDeferredScope(scope);
            vcChecker.replacePathVariables(pathVariables);
        }
    }

    private Set<String> immutableLambdaCaptureNames(CtLambda<?> lambda) {
        Set<String> names = new LinkedHashSet<>();
        for (CtVariableAccess<?> access : lambda
                .getElements(new TypeFilter<CtVariableAccess<?>>(CtVariableAccess.class))) {
            CtVariable<?> declaration = access.getVariable().getDeclaration();
            if (access instanceof CtFieldAccess<?> || access.getType() == null || !access.getType().isPrimitive()
                    || declaration == null || declaration.hasParent(lambda))
                continue;
            // Java requires captured locals and parameters to be final or effectively final, including blank
            // locals assigned before capture. Their primitive values cannot change before invocation.
            if (!(declaration instanceof CtLocalVariable<?> || declaration instanceof CtParameter<?>))
                continue;
            names.add(access.getVariable().getSimpleName());
        }
        for (RefinedVariable rv : context.getCtxInstanceVars())
            if (rv instanceof VariableInstance instance
                    && instance.getParent().map(parent -> names.contains(parent.getName())).orElse(false))
                names.add(instance.getName());
        return names;
    }

    private void havocLambdaCaptures(CtLambda<?> lambda) {
        Set<String> names = new LinkedHashSet<>();
        for (CtVariableAccess<?> access : lambda
                .getElements(new TypeFilter<CtVariableAccess<?>>(CtVariableAccess.class))) {
            CtVariable<?> declaration = access.getVariable().getDeclaration();
            if (declaration != null && declaration.hasParent(lambda))
                continue;
            if (access instanceof CtFieldAccess<?> field) {
                names.add(Utils.qualifyFieldName(field.getVariable()));
            } else if (access instanceof CtSuperAccess<?> parent) {
                if (parent.getTarget() == null || parent.getTarget().isImplicit())
                    names.add(Keys.THIS);
            } else if (access.getType() != null && !access.getType().isPrimitive()) {
                names.add(access.getVariable().getSimpleName());
            }
        }
        for (CtThisAccess<?> self : lambda.getElements(new TypeFilter<CtThisAccess<?>>(CtThisAccess.class))) {
            CtType<?> owner = self.getParent(CtType.class);
            if (owner != null && self.getType() != null
                    && self.getType().getQualifiedName().equals(owner.getQualifiedName()))
                names.add(Keys.THIS);
        }
        for (String name : names) {
            if (!(context.getVariableByName(name)instanceof Variable variable))
                continue;
            String instanceName = String.format(Formats.INSTANCE, name, context.getCounter());
            Predicate declared = variable.getMainRefinement().substituteVariable(name, instanceName);
            context.addInstanceToContext(instanceName, variable.getType(), declared, lambda);
            context.addRefinementInstanceToVariable(name, instanceName);
        }
    }

    @Override
    public void visitCtIf(CtIf ifElement) {
        CtExpression<Boolean> exp = ifElement.getCondition();
        Predicate expRefs = getExpressionRefinements(exp);

        String pathVarName = GeneratedNames.of(GeneratedNames.IF_CONDITION, context.getCounter());
        // A value refinement constrains the result of evaluating the expression; it is not
        // itself the truth value selecting the branch. Calls without a wildcard likewise
        // provide no information about their boolean result.
        boolean valueIsCondition = expRefs.getVariableNames().contains(Keys.WILDCARD) || exp instanceof CtInvocation<?>
                || isUninformativeCondition(expRefs, exp);
        expRefs = expRefs.substituteVariable(Keys.WILDCARD, pathVarName);
        Predicate lastExpRefs = substituteAllVariablesForLastInstance(expRefs);
        if (canCompleteNormally(ifElement.getThenStatement()) || ifElement.getElseStatement() == null
                || canCompleteNormally(ifElement.getElseStatement()))
            lastExpRefs = snapshotMutableVariables(lastExpRefs, exp);
        expRefs = Predicate.createConjunction(expRefs, lastExpRefs);

        // TODO Change in future
        if (expRefs.getVariableNames().contains("null")) {
            expRefs = new Predicate();
            lastExpRefs = new Predicate();
            valueIsCondition = true;
        }

        Predicate branchGuard = valueIsCondition ? Predicate.createVar(pathVarName) : expRefs;
        // The joined instances are read after the if, where a variable's name stands for its latest instance; the
        // guard must name the instances the condition read (`other == d` would otherwise compare the joined d)
        Predicate joinGuard = valueIsCondition ? branchGuard : lastExpRefs;
        Predicate thenRefs = valueIsCondition ? Predicate.createConjunction(expRefs, branchGuard) : branchGuard;
        Predicate elseRefs = valueIsCondition ? Predicate.createConjunction(expRefs, branchGuard.negate())
                : branchGuard.negate();
        RefinedVariable freshRV = context.addInstanceToContext(pathVarName, factory.Type().BOOLEAN_PRIMITIVE, thenRefs,
                exp);
        keepFreshValues(joinGuard);
        vcChecker.addPathVariable(freshRV);

        context.variablesNewIfCombination();
        context.variablesSetBeforeIf();
        context.enterContext();

        // each branch starts from the path conditions before the if; the conditions it adds or drops (see
        // keepPathVariablesOnCurrentValue for the ones assignments rename) hold only on its own paths
        List<RefinedVariable> pathBefore = vcChecker.getPathVariables();

        // VISIT THEN
        context.enterContext();
        visitCtBlock(ifElement.getThenStatement());
        boolean thenCompletes = canCompleteNormally(ifElement.getThenStatement());
        if (thenCompletes) {
            context.variablesSetThenIf();
        }
        contextHistory.saveContext(ifElement.getThenStatement(), context);
        context.exitContext();
        List<RefinedVariable> pathAfterThen = vcChecker.getPathVariables();
        Predicate thenRefsAtEnd = freshRV.getRefinement();

        // VISIT ELSE
        boolean elseCompletes = true;
        vcChecker.replacePathVariables(pathBefore);
        context.newRefinementToVariableInContext(pathVarName, elseRefs);
        if (ifElement.getElseStatement() != null) {
            context.enterContext();
            visitCtBlock(ifElement.getElseStatement());
            elseCompletes = canCompleteNormally(ifElement.getElseStatement());
            if (elseCompletes) {
                context.variablesSetElseIf();
            }
            contextHistory.saveContext(ifElement.getElseStatement(), context);
            context.exitContext();
        }
        // end
        if (thenCompletes == elseCompletes) {
            // only the conditions from before the if that both branches kept hold after it
            List<RefinedVariable> pathAfterElse = vcChecker.getPathVariables();
            vcChecker.replacePathVariables(pathBefore.stream()
                    .filter(rv -> pathAfterThen.contains(rv) && pathAfterElse.contains(rv)).toList());
            // Reset the path variable's refinement to the original condition after the if,
            // so branch-local truth assertions (and any typestate they imply) don't leak past the join.
            context.newRefinementToVariableInContext(pathVarName, lastExpRefs);
            vcChecker.removePathVariable(freshRV);
        } else if (thenCompletes) {
            // the path conditions are those of the only branch that reaches the code after the if
            vcChecker.replacePathVariables(pathAfterThen);
            context.newRefinementToVariableInContext(pathVarName, thenRefsAtEnd);
        }
        context.exitContext();
        context.variablesCombineFromIf(joinGuard);
        context.variablesFinishIfCombination();
    }

    @Override
    public <S> void visitCtSwitch(CtSwitch<S> switchStatement) {
        if (!visitSwitch(switchStatement))
            super.visitCtSwitch(switchStatement);
    }

    @Override
    public <T, S> void visitCtSwitchExpression(CtSwitchExpression<T, S> switchExpression) {
        if (!visitSwitch(switchExpression))
            super.visitCtSwitchExpression(switchExpression);
    }

    /**
     * Checks a switch as the chain of ifs that tests its labels in turn (see visitCtIf): each case is checked from the
     * state before the switch, knowing that the selector equals one of its labels, and the default case knowing that it
     * equals none of the others. A case that falls through goes on into the next one. The states of the cases that
     * reach the end of the switch are joined after it. Pattern and guarded cases are not modelled.
     *
     * @return whether the switch was checked, false when it has pattern or guarded cases
     */
    private boolean visitSwitch(CtAbstractSwitch<?> switchElement) {
        List<CtCase<?>> cases = new ArrayList<>(switchElement.getCases());
        if (cases.stream().anyMatch(c -> c.getGuard() != null
                || c.getCaseExpressions().stream().anyMatch(label -> label instanceof CtPattern)))
            return false;
        CtExpression<?> selector = switchElement.getSelector();
        scan(selector);
        // the selector is evaluated once, so the cases compare its value then, not what its variables hold later
        String selectorName = GeneratedNames.of(GeneratedNames.SWITCH_SELECTOR, context.getCounter());
        Predicate selectorRefs = getRefinement(selector).substituteVariable(Keys.WILDCARD, selectorName);
        selectorRefs = snapshotMutableVariables(substituteAllVariablesForLastInstance(selectorRefs), selector);
        context.addInstanceToContext(selectorName, selector.getType(), selectorRefs, selector);

        // the cases with no statements share the statements of the next case, the default one is tested last
        List<CaseEntry> entries = new ArrayList<>();
        CaseEntry defaultEntry = null;
        List<Predicate> labels = new ArrayList<>();
        boolean isDefault = false;
        int start = 0;
        for (int i = 0; i < cases.size(); i++) {
            CtCase<?> c = cases.get(i);
            for (CtExpression<?> label : c.getCaseExpressions()) {
                scan(label);
                labels.add(getRefinement(label));
            }
            isDefault |= c.getCaseExpressions().isEmpty() || c.getIncludesDefault();
            if (c.getStatements().isEmpty() && i < cases.size() - 1)
                continue;
            CaseEntry entry = new CaseEntry(start, labels);
            if (isDefault)
                defaultEntry = entry;
            else
                entries.add(entry);
            labels = new ArrayList<>();
            isDefault = false;
            start = i + 1;
        }
        if (defaultEntry != null)
            entries.add(defaultEntry);
        visitCases(switchElement, cases, entries, 0, selectorName, defaultEntry != null, new HashSet<>());
        return true;
    }

    /** A case to which the selector jumps when it equals one of {@code labels}, by their refinements */
    private record CaseEntry(int start, List<Predicate> labels) {
        /** That the selector equals one of the labels, or null when a label has no known value */
        Predicate matches(String selectorName) {
            Predicate matches = null;
            for (Predicate label : labels) {
                if (!label.getVariableNames().contains(Keys.WILDCARD))
                    return null;
                Predicate equals = label.substituteVariable(Keys.WILDCARD, selectorName);
                matches = matches == null ? equals : Predicate.createDisjunction(matches, equals);
            }
            return matches;
        }
    }

    /**
     * Checks the entries of a switch from {@code index} on, as an if that tests the one at {@code index} and checks the
     * others in its else, the last one being the default case if there is one
     *
     * @return whether the end of the switch can be reached from here
     */
    private boolean visitCases(CtAbstractSwitch<?> switchElement, List<CtCase<?>> cases, List<CaseEntry> entries,
            int index, String selectorName, boolean hasDefault, Set<CtCase<?>> checked) {
        // no label matches and there is no default case: a switch expression then throws
        if (index == entries.size())
            return !(switchElement instanceof CtSwitchExpression<?, ?>);
        CaseEntry entry = entries.get(index);
        if (hasDefault && index == entries.size() - 1)
            return visitCasesFrom(switchElement, cases, entry.start(), checked);

        String pathVarName = GeneratedNames.of(GeneratedNames.CASE_CONDITION, context.getCounter());
        // a label with no known value gives no information about which way the test went
        Predicate matches = entry.matches(selectorName);
        Predicate branchGuard = matches != null ? matches : Predicate.createVar(pathVarName);
        RefinedVariable pathVar = context.addInstanceToContext(pathVarName, factory.Type().BOOLEAN_PRIMITIVE,
                branchGuard, cases.get(entry.start()));
        keepFreshValues(branchGuard);
        vcChecker.addPathVariable(pathVar);

        context.variablesNewIfCombination();
        context.variablesSetBeforeIf();
        context.enterContext();

        context.enterContext();
        boolean thenReaches = visitCasesFrom(switchElement, cases, entry.start(), checked);
        if (thenReaches)
            context.variablesSetThenIf();
        context.exitContext();

        context.newRefinementToVariableInContext(pathVarName, branchGuard.negate());
        context.enterContext();
        boolean elseReaches = visitCases(switchElement, cases, entries, index + 1, selectorName, hasDefault, checked);
        if (elseReaches)
            context.variablesSetElseIf();
        context.exitContext();

        if (thenReaches == elseReaches) {
            context.newRefinementToVariableInContext(pathVarName, matches != null ? matches : new Predicate());
            vcChecker.removePathVariable(pathVar);
        } else {
            // keep the guard of the only branch that reaches the end of the switch
            context.newRefinementToVariableInContext(pathVarName, thenReaches ? branchGuard : branchGuard.negate());
        }
        context.exitContext();
        context.variablesCombineFromIf(branchGuard);
        context.variablesFinishIfCombination();
        return thenReaches || elseReaches;
    }

    /**
     * Checks the statements of the case at {@code start}, and of the next cases while they fall through. The path
     * conditions they add are dropped after them.
     *
     * @return whether they reach the end of the switch
     */
    private boolean visitCasesFrom(CtAbstractSwitch<?> switchElement, List<CtCase<?>> cases, int start,
            Set<CtCase<?>> checked) {
        List<RefinedVariable> pathVariables = vcChecker.getPathVariables();
        List<CtCFlowBreak> exits = new ArrayList<>();
        int end = start;
        boolean completes;
        while (true) {
            CtCase<?> c = cases.get(end);
            if (!checked.add(c))
                removeCheckMetadata(c, List.of()); // checked again after falling through from another case
            for (CtStatement statement : c.getStatements())
                scan(statement);
            exits.addAll(c.getElements(new TypeFilter<>(CtCFlowBreak.class)).stream()
                    .filter(jump -> leaves(jump, switchElement)).toList());
            List<CtStatement> statements = c.getStatements();
            completes = statements.isEmpty() || canCompleteNormally(statements.get(statements.size() - 1));
            if (!completes || c.getCaseKind() == CaseKind.ARROW || end == cases.size() - 1)
                break;
            end++;
        }
        List<CtStatement> last = cases.get(end).getStatements();
        CtStatement lastExit = last.isEmpty() ? null : endingJump(last.get(last.size() - 1));
        // the states where a break or yield inside a statement leaves the switch are not followed: forget what these
        // cases change
        if (exits.stream().anyMatch(jump -> jump != lastExit))
            for (CtCase<?> c : cases.subList(start, end + 1))
                for (String name : changedIn(c, switchElement))
                    forgetChanges(name, new Predicate(), c);
        vcChecker.restorePathVariables(pathVariables);
        return completes || !exits.isEmpty();
    }

    /** Whether {@code jump} is a break or yield that leaves {@code switchElement} */
    private static boolean leaves(CtCFlowBreak jump, CtAbstractSwitch<?> switchElement) {
        if (jump instanceof CtBreak breakStatement)
            return jumpTarget(breakStatement) == switchElement;
        return jump instanceof CtYieldStatement && jump.getParent(CtSwitchExpression.class) == switchElement;
    }

    /** The jump that a statement ends with, as the last statement of its blocks */
    private static CtStatement endingJump(CtStatement statement) {
        if (statement instanceof CtBlock<?> block)
            return block.getStatements().isEmpty() ? null : endingJump(block.getLastStatement());
        return statement instanceof CtCFlowBreak ? statement : null;
    }

    private Predicate snapshotMutableVariables(Predicate predicate, CtExpression<?> condition) {
        // An unchanged parameter or field can keep its name; a later write must not change this guard's meaning.
        CtExecutable<?> executable = condition.getParent(CtExecutable.class);
        Set<CtVariable<?>> written = new LinkedHashSet<>();
        if (executable != null)
            for (CtVariableWrite<?> write : executable
                    .getElements(new TypeFilter<CtVariableWrite<?>>(CtVariableWrite.class)))
                if (write.getVariable().getDeclaration() != null)
                    written.add(write.getVariable().getDeclaration());
        Set<String> mutable = new LinkedHashSet<>();
        for (CtVariableRead<?> read : condition.getElements(new TypeFilter<CtVariableRead<?>>(CtVariableRead.class))) {
            if (!written.contains(read.getVariable().getDeclaration()))
                continue;
            if (read instanceof CtFieldRead<?> fieldRead)
                mutable.add(Utils.qualifyFieldName(fieldRead.getVariable()));
            else if (read.getVariable().getDeclaration() instanceof CtParameter<?>)
                mutable.add(read.getVariable().getSimpleName());
        }
        for (String name : predicate.getVariableNames()) {
            if (!mutable.contains(name) || !(context.getVariableByName(name)instanceof Variable variable)
                    || variable.getLastInstance().isPresent())
                continue;
            String snapshot = String.format(Formats.INSTANCE, name, context.getCounter());
            context.addInstanceToContext(snapshot, variable.getType(),
                    variable.getMainRefinement().substituteVariable(name, snapshot), condition);
            context.addRefinementInstanceToVariable(name, snapshot);
            predicate = predicate.substituteVariable(name, snapshot);
        }
        return predicate;
    }

    /**
     * The fresh values a condition creates (such as a call's result) belong to the enclosing block, but the branch
     * guard ends up in the joined instances of the variables changed in the if, which can outlive that block (an if
     * nested in another if's branch). Keeps those values, and the fresh values their refinements use, in the context.
     */
    private void keepFreshValues(Predicate predicate) {
        keepFreshValues(predicate, new LinkedHashSet<>());
    }

    private void keepFreshValues(Predicate predicate, Set<String> visited) {
        for (String name : predicate.getVariableNames()) {
            if (!visited.add(name))
                continue;
            RefinedVariable value = context.getVariableByName(name);
            if (value == null)
                continue;
            if (GeneratedNames.isGenerated(name))
                context.addInstanceVariable(value);
            keepFreshValues(value.getMainRefinement(), visited);
        }
    }

    /**
     * A condition is uninformative when its refinement is the trivial {@code true} predicate yet the expression itself
     * is not a boolean literal — i.e. the verifier has no symbolic information to relate the branch to. Treating such a
     * condition as {@code true} would force every if-then to be taken, producing spurious state-refinement errors.
     */
    private boolean isUninformativeCondition(Predicate conditionRefinement, CtExpression<Boolean> condition) {
        if (!conditionRefinement.isBooleanTrue())
            return false;
        return !(condition instanceof CtLiteral<?> literal && literal.getValue() instanceof Boolean);
    }

    /**
     * Best-effort normal-completion check (JLS §14.21): branches that always {@code return}, {@code throw},
     * {@code break} or {@code continue} cannot contribute state to code following the {@code if}, so their post-context
     * must be discarded at the join.
     *
     * <p>
     * A statement that a labelled {@code break} leaves completes normally, since execution goes on after it.
     *
     * <p>
     * Not currently handled (treated conservatively as completing normally): {@code switch} where every case exits,
     * {@code try}/{@code catch}/{@code finally} flow, and infinite loops such as {@code while (true)}. Extending this
     * list only tightens precision.
     */
    boolean canCompleteNormally(CtStatement statement) {
        if (statement == null || isLeftByLabelledBreak(statement))
            return true;
        if (statement instanceof CtReturn<?> || statement instanceof CtThrow || statement instanceof CtBreak
                || statement instanceof CtContinue || statement instanceof CtYieldStatement)
            return false;
        if (statement instanceof CtBlock<?> block) {
            List<CtStatement> statements = block.getStatements();
            return statements.isEmpty() || canCompleteNormally(statements.get(statements.size() - 1));
        }
        if (statement instanceof CtIf nestedIf) {
            CtStatement elseStatement = nestedIf.getElseStatement();
            // No else means the false path always falls through.
            if (elseStatement == null)
                return true;
            return canCompleteNormally(nestedIf.getThenStatement()) || canCompleteNormally(elseStatement);
        }
        return true;
    }

    private static boolean isLeftByLabelledBreak(CtStatement statement) {
        return statement.getLabel() != null && statement.getElements(new TypeFilter<>(CtBreak.class)).stream()
                .anyMatch(jump -> jump.getTargetLabel() != null && jump.getLabelledStatement() == statement);
    }

    @Override
    public void visitCtTry(CtTry tryBlock) {
        tryChecker.visitTry(tryBlock);
    }

    @Override
    public void visitCtTryWithResource(CtTryWithResource tryWithResource) {
        tryChecker.visitTry(tryWithResource);
    }

    @Override
    public void visitCtWhile(CtWhile whileLoop) {
        visitLoop(whileLoop, states -> {
            scan(whileLoop.getLoopingExpression());
            recordExit(states, whileLoop.getLoopingExpression());
            assumeLoopCondition(whileLoop.getLoopingExpression());
            scanBody(whileLoop, states);
        });
    }

    @Override
    public void visitCtFor(CtFor forLoop) {
        scan(forLoop.getForInit());
        visitLoop(forLoop, states -> {
            scan(forLoop.getExpression());
            recordExit(states, forLoop.getExpression());
            assumeLoopCondition(forLoop.getExpression());
            scanBody(forLoop, states);
            // the update runs after the body, so the body sees the values the condition was checked on
            scan(forLoop.getForUpdate());
        });
    }

    @Override
    public void visitCtDo(CtDo doLoop) {
        visitLoop(doLoop, states -> {
            // the condition is not checked before the first iteration, so it is not assumed in the body
            scanBody(doLoop, states);
            scan(doLoop.getLoopingExpression());
            recordExit(states, doLoop.getLoopingExpression());
            // the next iteration starts only if the condition holds
            assumeLoopCondition(doLoop.getLoopingExpression());
        });
    }

    @Override
    public void visitCtForEach(CtForEach forEach) {
        // the iterable is evaluated once, before the first iteration
        scan(forEach.getExpression());
        visitLoop(forEach, states -> {
            states.recordExit();
            scan(forEach.getVariable());
            scanBody(forEach, states);
        });
    }

    @Override
    public void visitCtBreak(CtBreak breakStatement) {
        super.visitCtBreak(breakStatement);
        loopLeftBy(breakStatement).ifPresent(LoopTypestates::recordBreak);
    }

    @Override
    public void visitCtContinue(CtContinue continueStatement) {
        super.visitCtContinue(continueStatement);
        loopLeftBy(continueStatement).ifPresent(states -> {
            states.recordContinue();
            invariants.get(states.loop()).recordContinue();
        });
    }

    /**
     * Checks a loop for any number of iterations. What the loop may change is havocked (keeps only its declared
     * refinement, which every assignment re-checks) before it and again after it, except the typestates of the local
     * objects it may change, which are computed over its iterations (see {@link LoopTypestates}), and the invariants
     * inferred for the {@code int} local variables it changes, which hold at its head (see {@link LoopInvariants}).
     * Path conditions added inside the loop (e.g. the loop condition, or an {@code if (...) break;}) are dropped after
     * it.
     */
    private void visitLoop(CtLoop loop, Consumer<LoopTypestates> iteration) {
        List<RefinedVariable> pathVariables = vcChecker.getPathVariables();
        // a field may also change in a method the loop calls, out of sight here, so fields are only havocked; and
        // typestates are only followed through jumps whose states are recorded, else they are havocked too
        Set<String> locals = followsJumps(loop) ? changedIn(loop).stream().filter(name -> !isField(name))
                .collect(Collectors.toCollection(LinkedHashSet::new)) : Set.of();
        LoopTypestates states = new LoopTypestates(this, loop, locals);
        Set<String> previous = lastInferred.remove(loop);
        if (previous == null)
            forgetInferredNestedIn(loop);
        LoopInvariants loopInvariants = new LoopInvariants(this, loop,
                locals.stream().filter(this::isIntVariable).toList(), previous);
        havocChangedIn(loop, states.tracked());
        loops.push(states);
        invariants.put(loop, loopInvariants);
        try {
            checkUntilFixpoint(states, loopInvariants, iteration);
            lastInferred.put(loop, loopInvariants.inferred());
        } finally {
            loops.pop();
            invariants.remove(loop);
            if (loops.isEmpty())
                lastInferred.clear();
        }
        vcChecker.restorePathVariables(pathVariables);
        havocChangedIn(loop, states.tracked());
        if (exitsAtHeadThroughCondition(loop))
            loopInvariants.afterLoop();
        states.finishLoop();
    }

    /**
     * Checks iterations of a loop from the typestates and invariants at its head until they stop changing. Every check
     * starts from the facts before the loop, with what it changes havocked; only the head typestates and invariants
     * differ. What a check adds (variables, instances, path conditions, metadata) is dropped before the next one.
     *
     * <p>
     * An earlier check starts from fewer states and more invariants than the last one, so an error that stops it is
     * also an error of the last one. It is only reported once the invariants it assumes are proved, with the statement
     * where it stopped skipped (see {@link LoopInvariants}). Only the last check keeps the errors recorded without
     * stopping it (e.g. in a lambda).
     */
    private void checkUntilFixpoint(LoopTypestates states, LoopInvariants loopInvariants,
            Consumer<LoopTypestates> iteration) {
        List<RefinedVariable> pathVariables = vcChecker.getPathVariables();
        while (true) {
            Set<LJError> errors = new LinkedHashSet<>(diagnostics.getErrors());
            removeCheckMetadata(states.loop());
            context.enterContext();
            try {
                states.startIteration();
                loopInvariants.startIteration();
                iteration.accept(states);
                states.recordNextIteration();
                loopInvariants.recordNextIteration();
            } catch (LJError e) {
                if (!loopInvariants.checkAgainAfterError(statement -> canSkip(statement, states))) {
                    if (e instanceof RefinementError error)
                        LoopInvariantHint.addTo(error,
                                loops.stream().map(loop -> invariants.get(loop.loop())).toList());
                    throw e;
                }
                diagnostics.getErrors().retainAll(errors);
                forgetInferredNestedIn(states.loop());
                continue;
            } finally {
                context.exitContext();
                vcChecker.replacePathVariables(pathVariables);
            }
            boolean typestatesStable = states.reachedFixpoint();
            if (loopInvariants.reachedFixpoint() && typestatesStable) {
                if (!loopInvariants.checkSkippedAgain())
                    return;
                forgetInferredNestedIn(states.loop());
            }
            diagnostics.getErrors().retainAll(errors);
        }
    }

    /**
     * Forgets the invariants inferred for the loops nested in {@code loop}, before a check of its body that may start
     * from more facts than the last one (it no longer skips a statement)
     */
    private void forgetInferredNestedIn(CtLoop loop) {
        lastInferred.keySet().removeIf(nested -> nested.hasParent(loop));
    }

    /**
     * Removes the metadata that checking a loop puts on its elements: unlike the context it is not scoped, so it could
     * refer to what an earlier check dropped (e.g. the receiver of a call in a lambda). The parts checked once before
     * the loop (a for's initialization, a for-each's iterable) and local class members, which carry their contracts,
     * keep theirs.
     */
    private static void removeCheckMetadata(CtLoop loop) {
        List<CtElement> checkedBefore = new ArrayList<>();
        if (loop instanceof CtFor forLoop)
            checkedBefore.addAll(forLoop.getForInit());
        if (loop instanceof CtForEach forEach)
            checkedBefore.add(forEach.getExpression());
        removeCheckMetadata(loop, checkedBefore);
    }

    private static void removeCheckMetadata(CtElement checked, List<CtElement> checkedBefore) {
        for (CtElement element : checked.getElements((CtElement e) -> true)) {
            if (element instanceof CtTypeMember
                    || (element instanceof CtParameter<?> && element.getParent() instanceof CtTypeMember)
                    || checkedBefore.stream().anyMatch(before -> element == before || element.hasParent(before)))
                continue;
            for (String key : CHECK_METADATA)
                element.putMetadata(key, null);
        }
    }

    /**
     * Records the states where the loop exits through its condition, which are those where the condition is false: none
     * if there is no condition or it is {@code true}
     */
    private void recordExit(LoopTypestates states, CtExpression<Boolean> condition) {
        if (condition == null)
            return;
        RefinedVariable conditionIsFalse = assumeCondition(condition, false, GeneratedNames.LOOP_CONDITION);
        states.recordExit();
        if (conditionIsFalse != null)
            vcChecker.removePathVariable(conditionIsFalse);
    }

    @Override
    public void scan(CtElement element) {
        LoopInvariants loopInvariants = element instanceof CtStatement statement ? invariantsOfBodyWith(statement)
                : null;
        if (loopInvariants == null) {
            super.scan(element);
            return;
        }
        CtStatement statement = (CtStatement) element;
        if (loopInvariants.skips(statement)) {
            skip(statement);
            return;
        }
        try {
            super.scan(statement);
        } catch (LJError e) {
            loopInvariants.stoppedAt(statement);
            throw e;
        }
    }

    /** The invariants of the loop being checked whose body is {@code statement} or a block of it, if any */
    private LoopInvariants invariantsOfBodyWith(CtStatement statement) {
        if (invariants.isEmpty() || !statement.isParentInitialized())
            return null;
        CtElement parent = statement.getParent();
        if (parent instanceof CtBlock<?> && parent.isParentInitialized() && parent.getParent()instanceof CtLoop loop
                && loop.getBody() == parent)
            return invariants.get(loop);
        return parent instanceof CtLoop loop && loop.getBody() == statement ? invariants.get(loop) : null;
    }

    /**
     * Whether a statement of a loop body can be skipped, as if it changed anything it may change: it is not a local
     * class, continues no loop outside it (whose next iteration would be missed), and changes no object whose
     * typestates the loop follows
     */
    private boolean canSkip(CtStatement statement, LoopTypestates states) {
        return !(statement instanceof CtClass<?>)
                && statement.getElements(new TypeFilter<>(CtContinue.class)).stream().allMatch(jump -> {
                    CtElement target = jumpTarget(jump);
                    return target == statement || target.hasParent(statement);
                }) && changedIn(statement, statement).stream().noneMatch(states.tracked()::contains);
    }

    /** Instead of checking a statement, forgets what it may change, and declares the variable it declares, if any */
    private void skip(CtStatement statement) {
        for (String name : changedIn(statement, statement))
            forgetChanges(name, new Predicate(), statement);
        if (statement instanceof CtLocalVariable<?> localVariable)
            declareWithoutValue(localVariable);
    }

    /** Checks the body of a loop, up to the point after it where its continues join */
    private void scanBody(CtLoop loop, LoopTypestates states) {
        List<RefinedVariable> pathVariables = vcChecker.getPathVariables();
        CtStatement body = loop.getBody(); // null for an empty statement body, as in for (...);
        scan(body);
        boolean completes = canCompleteNormally(body);
        LoopInvariants loopInvariants = invariants.get(loop);
        if (body != null && body.getElements(new TypeFilter<>(CtContinue.class)).stream()
                .anyMatch(jump -> jumpTarget(jump) == loop)) {
            // a continue reaches the end of the body from any point of it, skipping its facts and assignments
            List<Predicate> joinedFacts = loopInvariants.atJoin(completes);
            vcChecker.restorePathVariables(pathVariables);
            havocChangedIn(loop, states.tracked());
            loopInvariants.joined(joinedFacts);
        }
        states.endBody(completes);
        loopInvariants.endBody(completes);
    }

    /**
     * Whether the code after a loop is only reached from its head, where the condition is false: the loop is not a
     * do-while, which exits after its body, no break leaves it, and its condition writes no variable
     */
    private static boolean exitsAtHeadThroughCondition(CtLoop loop) {
        CtExpression<Boolean> condition = LoopInvariants.condition(loop);
        return !(loop instanceof CtDo)
                && loop.getElements(new TypeFilter<>(CtBreak.class)).stream()
                        .noneMatch(jump -> jumpTarget(jump) == loop)
                && (condition == null || condition.getElements(new TypeFilter<>(CtVariableWrite.class)).isEmpty());
    }

    /** The loop being checked that {@code jump} leaves, if any */
    private Optional<LoopTypestates> loopLeftBy(CtLabelledFlowBreak jump) {
        CtElement target = jumpTarget(jump);
        return loops.stream().filter(states -> states.loop() == target).findFirst();
    }

    /** The statement a break or continue leaves: its label's, else the innermost loop, or switch for a break */
    private static CtElement jumpTarget(CtLabelledFlowBreak jump) {
        if (jump.getTargetLabel() != null)
            return jump.getLabelledStatement();
        return jump.getParent(e -> e instanceof CtLoop || (jump instanceof CtBreak && isSwitch(e)));
    }

    private static boolean isSwitch(CtElement element) {
        return element instanceof CtSwitch<?> || element instanceof CtSwitchExpression<?, ?>;
    }

    /**
     * Whether the states at every jump in the loop are recorded where it goes: each jump goes to a loop or leaves a
     * switch (not a labelled block, which joins no states), and runs no finally block or resource closing on its way,
     * which could change states after they are recorded
     */
    private static boolean followsJumps(CtLoop loop) {
        return loop.getElements(new TypeFilter<>(CtLabelledFlowBreak.class)).stream().allMatch(jump -> {
            CtElement target = jumpTarget(jump);
            return (target instanceof CtLoop || isSwitch(target)) && !leavesTryWithCleanup(jump, target);
        });
    }

    private static boolean leavesTryWithCleanup(CtLabelledFlowBreak jump, CtElement target) {
        CtTry enclosing = jump.getParent(CtTry.class);
        while (enclosing != null && enclosing.hasParent(target)) {
            if (enclosing.getFinalizer() != null || enclosing instanceof CtTryWithResource)
                return true;
            enclosing = enclosing.getParent(CtTry.class);
        }
        return false;
    }

    /** Havocs what the loop may change, except the {@code tracked} typestates */
    private void havocChangedIn(CtLoop loop, Set<String> tracked) {
        for (String name : changedIn(loop))
            if (!tracked.contains(name))
                forgetChanges(name, new Predicate(), loop);
    }

    /**
     * Gives a variable a new instance that keeps only its declared refinement and {@code known}, since the facts on its
     * previous instances may no longer hold
     */
    void forgetChanges(String name, Predicate known, CtElement element) {
        if (!(context.getVariableByName(name)instanceof Variable variable))
            return;
        vcChecker.keepPathVariablesOnCurrentValue(name);
        String instanceName = String.format(Formats.INSTANCE, name, context.getCounter());
        Predicate declared = variable.getMainRefinement().substituteVariable(name, instanceName);
        context.addInstanceToContext(instanceName, variable.getType(),
                Predicate.createConjunction(declared, known.substituteVariable(Keys.THIS, instanceName)), element);
        context.addRefinementInstanceToVariable(name, instanceName);
    }

    /**
     * What the loop may change: the variables it writes, the objects it calls state-changing methods on, and the fields
     * if it calls any method or constructor (which may write them)
     */
    private Set<String> changedIn(CtLoop loop) {
        return changedIn(loop, loop.getBody());
    }

    /** What {@code element} may change, but the variables declared in {@code scope}, which do not outlive it */
    private Set<String> changedIn(CtElement element, CtElement scope) {
        List<CtVariableAccess<?>> changed = new ArrayList<>(
                element.getElements(new TypeFilter<CtVariableWrite<?>>(CtVariableWrite.class)));
        List<CtAbstractInvocation<?>> calls = element
                .getElements(new TypeFilter<CtAbstractInvocation<?>>(CtAbstractInvocation.class));
        Set<String> names = new LinkedHashSet<>();
        for (CtAbstractInvocation<?> call : calls) {
            if (call instanceof CtInvocation<?> inv && mayChangeState(inv)) {
                if (inv.getTarget()instanceof CtVariableAccess<?> target)
                    changed.add(target);
                else if (inv.getTarget() != null && AuxStateHandler.isCurrentReceiver(inv.getTarget()))
                    names.add(Keys.THIS);
            }
        }
        for (CtVariableAccess<?> access : changed) {
            CtVariable<?> declaration = access.getVariable().getDeclaration();
            if (declaration != null && declaration.hasParent(scope))
                continue; // e.g. declared in a loop body: a new variable on each iteration
            names.add(access instanceof CtFieldAccess<?> field ? Utils.qualifyFieldName(field.getVariable())
                    : access.getVariable().getSimpleName());
        }
        if (!calls.isEmpty())
            context.getCtxVars().stream().map(RefinedVariable::getName).filter(RefinementTypeChecker::isField)
                    .forEach(names::add);
        return names;
    }

    /** Whether a name in the context is that of a variable of type {@code int} */
    private boolean isIntVariable(String name) {
        RefinedVariable variable = context.getVariableByName(name);
        return variable != null && variable.getType() != null
                && variable.getType().getQualifiedName().equals(Types.INT);
    }

    /** Whether a name in the context is that of a field of this */
    private static boolean isField(String name) {
        return name.startsWith(String.format(Formats.THIS, ""));
    }

    /**
     * Whether some method with the name and arity of the invoked one changes the state of its receiver. Methods
     * specified externally are registered under their qualified name.
     */
    private boolean mayChangeState(CtInvocation<?> invocation) {
        String name = invocation.getExecutable().getSimpleName();
        int arity = invocation.getArguments().size();
        return context.getCtxFunctions().stream().anyMatch(f -> Utils.getSimpleName(f.getName()).equals(name)
                && f.getArguments().size() == arity && f.getAllStates().stream().anyMatch(ObjectState::hasTo));
    }

    /**
     * Assumes the loop condition in the body, as a path condition on the values it was evaluated on (same encoding as
     * the condition of an if, see visitCtIf). Re-assigning a variable in the body keeps the condition on its old value.
     */
    private void assumeLoopCondition(CtExpression<Boolean> condition) {
        assumeCondition(condition, true, GeneratedNames.LOOP_CONDITION);
    }

    /**
     * Adds a path condition saying that {@code condition} evaluated to {@code holds}, on the values it was evaluated
     * on, in a path variable named after {@code kind}. Returns the path variable, so the caller can remove it where the
     * condition no longer applies, or null when nothing is assumed.
     */
    private RefinedVariable assumeCondition(CtExpression<Boolean> condition, boolean holds, String kind) {
        // conditions with side effects (e.g. (n = read()) > 0) are not encoded, so they assume nothing
        if (condition == null || hasSideEffects(condition))
            return null;
        Predicate refs = getRefinement(condition);
        if (isUninformativeCondition(refs, condition))
            return null;
        String pathVarName = GeneratedNames.of(kind, context.getCounter());
        boolean valueIsCondition = refs.getVariableNames().contains(Keys.WILDCARD);
        refs = refs.substituteVariable(Keys.WILDCARD, pathVarName);
        refs = Predicate.createConjunction(refs, substituteAllVariablesForLastInstance(refs));
        if (valueIsCondition) {
            refs = Predicate.createConjunction(refs, Predicate.createEquals(Predicate.createVar(pathVarName),
                    Predicate.createLit(String.valueOf(holds), Types.BOOLEAN)));
        } else if (!holds) {
            refs = refs.negate();
        }
        RefinedVariable pathVar = context.addInstanceToContext(pathVarName, factory.Type().BOOLEAN_PRIMITIVE, refs,
                condition);
        vcChecker.addPathVariable(pathVar);
        return pathVar;
    }

    @Override
    public <T> void visitCtArrayWrite(CtArrayWrite<T> arrayWrite) {
        super.visitCtArrayWrite(arrayWrite);
        CtExpression<?> index = arrayWrite.getIndexExpression();
        BuiltinFunctionPredicate fp = BuiltinFunctionPredicate.addToIndex(index.toString(), Keys.WILDCARD, arrayWrite);
        arrayWrite.putMetadata(Keys.REFINEMENT, fp);
    }

    @Override
    public <T> void visitCtConditional(CtConditional<T> conditional) {
        // each branch is checked knowing which way the condition went, as the branches of an if
        CtExpression<Boolean> condition = conditional.getCondition();
        scan(condition);
        Predicate value = conditionValue(condition);
        scanAssuming(conditional.getThenExpression(), condition, true);
        scanAssuming(conditional.getElseExpression(), condition, false);
        Predicate c = Predicate.createITE(value, getRefinement(conditional.getThenExpression()),
                getRefinement(conditional.getElseExpression()));
        conditional.putMetadata(Keys.REFINEMENT, c);
    }

    /**
     * The value of the condition of a conditional, as a fresh boolean: the wildcard of the condition's refinement is
     * the condition, while the wildcard of the conditional's refinement is its result. The fresh boolean keeps the
     * values the condition was evaluated on, as later writes (even in a branch) do not change which branch was taken.
     */
    private Predicate conditionValue(CtExpression<Boolean> condition) {
        String name = GeneratedNames.of(GeneratedNames.TERNARY_CONDITION, context.getCounter());
        Predicate refs = getRefinement(condition);
        Predicate value;
        // as in assumeCondition, conditions with side effects are not encoded, and uninformative ones say nothing
        if (hasSideEffects(condition) || isUninformativeCondition(refs, condition))
            value = new Predicate();
        else if (refs.getVariableNames().contains(Keys.WILDCARD) || condition instanceof CtInvocation<?>)
            value = refs.substituteVariable(Keys.WILDCARD, name);
        else
            value = Predicate.createEquals(Predicate.createVar(name), refs);
        value = snapshotMutableVariables(substituteAllVariablesForLastInstance(value), condition);
        context.addInstanceToContext(name, factory.Type().BOOLEAN_PRIMITIVE, value, condition);
        return Predicate.createVar(name);
    }

    private static boolean hasSideEffects(CtExpression<?> expression) {
        return !expression.getElements(new TypeFilter<>(CtVariableWrite.class)).isEmpty();
    }

    private void scanAssuming(CtExpression<?> branch, CtExpression<Boolean> condition, boolean holds) {
        RefinedVariable pathVar = assumeCondition(condition, holds, GeneratedNames.TERNARY_CONDITION);
        scan(branch);
        if (pathVar != null)
            vcChecker.removePathVariable(pathVar);
    }

    @Override
    public <T> void visitCtConstructorCall(CtConstructorCall<T> ctConstructorCall) {
        super.visitCtConstructorCall(ctConstructorCall);
        mfc.getConstructorInvocationRefinements(ctConstructorCall);
    }

    @Override
    public <T> void visitCtNewClass(CtNewClass<T> newClass) {
        super.visitCtNewClass(newClass);
    }

    // ############################### Inner Visitors
    // ##########################################
    private void checkAssignment(String name, CtTypeReference<?> type, CtExpression<?> ex, CtExpression<?> assignment,
            CtElement parentElem, CtElement varDecl) throws LJError {
        getPutVariableMetadata(ex, name);

        Predicate refinementFound = getAssignmentRefinement(name, assignment, parentElem);
        if (refinementFound == null) {
            RefinedVariable rv = context.getVariableByName(name);
            if (rv instanceof Variable) {
                refinementFound = rv.getMainRefinement();
            } else {
                refinementFound = new Predicate();
            }
        }
        checkVariableRefinements(refinementFound, name, type, parentElem, varDecl);
    }

    /**
     * Get the refinement for operator assignments (e.g. x += 1)
     */
    private Predicate getAssignmentRefinement(String name, CtExpression<?> assignment, CtElement parentElem)
            throws LJError {
        if (parentElem instanceof CtOperatorAssignment<?, ?> operatorAssignment) {
            return otc.getOperatorAssignmentRefinement(name, operatorAssignment);
        }
        return getRefinement(assignment);
    }

    private Predicate getExpressionRefinements(CtExpression<?> element) throws LJError {
        if (element instanceof CtFieldRead<?> fieldRead) {
            visitCtFieldRead(fieldRead);
            return getRefinement(element);
        } else if (element instanceof CtVariableRead<?> varRead) {
            visitCtVariableRead(varRead);
            return getRefinement(element);
        } else if (element instanceof CtBinaryOperator<?>) {
            CtBinaryOperator<?> binop = (CtBinaryOperator<?>) element;
            visitCtBinaryOperator(binop);
            return getRefinement(binop);
        } else if (element instanceof CtUnaryOperator<?>) {
            CtUnaryOperator<?> op = (CtUnaryOperator<?>) element;
            visitCtUnaryOperator(op);
            return getRefinement(op);
        } else if (element instanceof CtLiteral<?>) {
            CtLiteral<?> l = (CtLiteral<?>) element;
            return Predicate.createLit(l.getValue(), l);
        } else if (element instanceof CtInvocation<?>) {
            CtInvocation<?> inv = (CtInvocation<?>) element;
            visitCtInvocation(inv);
            return getRefinement(inv);
        }
        return getRefinement(element);
    }

    private Predicate substituteAllVariablesForLastInstance(Predicate c) {
        Predicate ret = c;
        List<String> ls = c.getVariableNames();
        for (String s : ls) {
            Optional<VariableInstance> rv = context.getLastVariableInstance(s);
            if (rv.isPresent()) {
                VariableInstance vi = rv.get();
                ret = ret.substituteVariable(s, vi.getName());
            }
        }
        return ret;
    }

    // ############################### Get Metadata
    // ##########################################

    /**
     * Gets the variable refinement from the context and puts it as metadata in the element
     * 
     * @param elem
     * @param name
     */
    private void getPutVariableMetadata(CtElement elem, String name) {
        Predicate cref = Predicate.createEquals(Predicate.createVar(Keys.WILDCARD), Predicate.createVar(name));
        Optional<VariableInstance> ovi = context.getLastVariableInstance(name);
        if (ovi.isPresent()) {
            cref = Predicate.createEquals(Predicate.createVar(Keys.WILDCARD), Predicate.createVar(ovi.get().getName()));
        }
        elem.putMetadata(Keys.REFINEMENT, cref);
    }
}
