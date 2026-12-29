package liquidjava.rj_language.opt;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import liquidjava.processor.VCImplication;
import liquidjava.rj_language.ast.BinaryExpression;
import liquidjava.rj_language.ast.Expression;
import liquidjava.rj_language.ast.Ite;
import liquidjava.rj_language.ast.LiteralChar;
import liquidjava.rj_language.ast.LiteralInt;
import liquidjava.rj_language.ast.LiteralReal;
import liquidjava.rj_language.ast.UnaryExpression;
import liquidjava.rj_language.ast.Var;

/**
 * Simplifies VCImplication chains by applying arithmetic identities inside refinements
 */
public class VCArithmeticSimplification extends VCExpressionSimplificationPass<List<Expression>> {

    private final Map<String, Boolean> integerBinders = new HashMap<>();

    public VCArithmeticSimplification() {
        this(null);
    }

    /** Retains the original binder types, even when another simplification pass removes a binder. */
    public VCArithmeticSimplification(VCImplication implication) {
        for (VCImplication row = implication; row != null; row = row.getNext()) {
            if (!row.hasBinder())
                continue;
            // Match the types the solver translates to Int; long currently uses Real.
            boolean integer = switch (row.getType().getQualifiedName()) {
            case "int", "short", "char", "java.lang.Integer", "java.lang.Short", "java.lang.Character" -> true;
            default -> false;
            };
            integerBinders.merge(row.getName(), integer, Boolean::logicalAnd);
        }
    }

    @Override
    protected List<Expression> initialContext() {
        return List.of();
    }

    @Override
    protected List<Expression> nextContext(List<Expression> nonZeroExpressions, VCImplication implication) {
        List<Expression> nextNonZeroExpressions = new ArrayList<>(nonZeroExpressions);
        addNonZeroExpression(implication.getRefinement().getExpression(), nextNonZeroExpressions);
        return nextNonZeroExpressions;
    }

    @Override
    protected Expression simplify(Expression expression, List<Expression> nonZeroExpressions) {
        return simplifyExpression(expression, nonZeroExpressions);
    }

    /**
     * Simplifies the first arithmetic identity found inside an expression
     */
    private Expression simplifyExpression(Expression expression, List<Expression> nonZeroExpressions) {
        if (expression instanceof BinaryExpression binary)
            return simplifyBinary(binary, nonZeroExpressions);
        if (expression instanceof UnaryExpression unary)
            return simplifyUnary(unary, nonZeroExpressions);
        if (expression instanceof Ite ite)
            return simplifyIte(ite, nonZeroExpressions);
        return expression.clone();
    }

    /**
     * Simplifies a binary expression by visiting operands before the current node
     */
    private Expression simplifyBinary(BinaryExpression binary, List<Expression> nonZeroExpressions) {
        Expression left = binary.getFirstOperand();
        Expression simplifiedLeft = simplifyExpression(left, nonZeroExpressions);
        if (!left.equals(simplifiedLeft))
            return new BinaryExpression(simplifiedLeft, binary.getOperator(), binary.getSecondOperand().clone());

        Expression right = binary.getSecondOperand();
        Expression simplifiedRight = simplifyExpression(right, nonZeroExpressions);
        if (!right.equals(simplifiedRight))
            return new BinaryExpression(left.clone(), binary.getOperator(), simplifiedRight);

        Expression simplifiedBinary = simplifyLocalBinary(left, right, binary.getOperator(), nonZeroExpressions);
        if (simplifiedBinary != null)
            return simplifiedBinary;

        return new BinaryExpression(left.clone(), binary.getOperator(), right.clone());
    }

    /**
     * Simplifies a unary expression by visiting its operand before the current node
     */
    private Expression simplifyUnary(UnaryExpression unary, List<Expression> nonZeroExpressions) {
        Expression operand = unary.getExpression();
        Expression simplifiedOperand = simplifyExpression(operand, nonZeroExpressions);
        if (!operand.equals(simplifiedOperand))
            return new UnaryExpression(unary.getOp(), simplifiedOperand);

        // -(-x) -> x
        if ("-".equals(unary.getOp()) && isNegation(operand))
            return negatedExpression(operand).clone();

        return new UnaryExpression(unary.getOp(), operand.clone());
    }

    /**
     * Simplifies a ternary expression by visiting condition, then branch, and else branch
     */
    private Expression simplifyIte(Ite ite, List<Expression> nonZeroExpressions) {
        Expression condition = ite.getCondition();
        Expression simplifiedCondition = simplifyExpression(condition, nonZeroExpressions);
        if (!condition.equals(simplifiedCondition))
            return new Ite(simplifiedCondition, ite.getThen().clone(), ite.getElse().clone());

        Expression thenExpression = ite.getThen();
        Expression simplifiedThen = simplifyExpression(thenExpression, nonZeroExpressions);
        if (!thenExpression.equals(simplifiedThen))
            return new Ite(condition.clone(), simplifiedThen, ite.getElse().clone());

        Expression elseExpression = ite.getElse();
        Expression simplifiedElse = simplifyExpression(elseExpression, nonZeroExpressions);
        if (!elseExpression.equals(simplifiedElse))
            return new Ite(condition.clone(), thenExpression.clone(), simplifiedElse);

        return new Ite(condition.clone(), thenExpression.clone(), elseExpression.clone());
    }

    /**
     * Dispatches a local binary arithmetic identity by operator
     */
    private Expression simplifyLocalBinary(Expression left, Expression right, String op,
            List<Expression> nonZeroExpressions) {
        return switch (op) {
        case "+" -> simplifyAddition(left, right);
        case "-" -> simplifySubtraction(left, right);
        case "*" -> simplifyMultiplication(left, right);
        case "/" -> simplifyDivision(left, right, nonZeroExpressions);
        case "%" -> simplifyModulo(left, right, nonZeroExpressions);
        default -> null;
        };
    }

    /**
     * Applies addition identities involving zero and unary negation
     */
    private Expression simplifyAddition(Expression left, Expression right) {
        // x + 0 -> x
        if (isZero(right))
            return left.clone();
        // 0 + x -> x
        if (isZero(left))
            return right.clone();
        // x + (-x) -> 0
        if (isNegation(right) && left.equals(negatedExpression(right)))
            return new LiteralInt(0);
        // (-x) + x -> 0
        if (isNegation(left) && negatedExpression(left).equals(right))
            return new LiteralInt(0);
        // x + (-y) -> x - y
        if (isNegation(right))
            return new BinaryExpression(left.clone(), "-", negatedExpression(right).clone());
        return null;
    }

    /**
     * Applies subtraction identities involving zero, same operands, and unary negation
     */
    private Expression simplifySubtraction(Expression left, Expression right) {
        // x - 0 -> x
        if (isZero(right))
            return left.clone();
        // 0 - x -> -x
        if (isZero(left))
            return new UnaryExpression("-", right.clone());
        // x - x -> 0
        if (left.equals(right))
            return new LiteralInt(0);
        // x - (-y) -> x + y
        if (isNegation(right))
            return new BinaryExpression(left.clone(), "+", negatedExpression(right).clone());
        return null;
    }

    /**
     * Applies multiplication identities involving one and zero
     */
    private Expression simplifyMultiplication(Expression left, Expression right) {
        // x * 1 -> x
        if (isOne(right))
            return left.clone();
        // 1 * x -> x
        if (isOne(left))
            return right.clone();
        // x * 0 -> 0
        if (isZero(right))
            return right.clone();
        // 0 * x -> 0
        if (isZero(left))
            return left.clone();
        return null;
    }

    /**
     * Applies division identities, using prior non-zero premises when needed
     */
    private Expression simplifyDivision(Expression left, Expression right, List<Expression> nonZeroExpressions) {
        // x / 1 -> x
        if (isOne(right))
            return left.clone();
        // 0 / x -> 0 (x != 0)
        if (isZero(left) && isNonZero(right, nonZeroExpressions))
            return left.clone();
        // x / x -> 1 (x != 0)
        if (left.equals(right) && isNonZero(right, nonZeroExpressions))
            return new LiteralInt(1);
        return null;
    }

    /**
     * Applies modulo identities, using prior non-zero premises when needed
     */
    private Expression simplifyModulo(Expression left, Expression right, List<Expression> nonZeroExpressions) {
        // x % 1 -> 0 only for integer operands: a real remainder may be fractional.
        if (right instanceof LiteralInt literal && literal.getValue() == 1 && isInteger(left))
            return new LiteralInt(0);
        // x % x -> 0 (x != 0)
        if (left.equals(right) && isNonZero(right, nonZeroExpressions))
            return new LiteralInt(0);
        return null;
    }

    /** Whether the expression is known to have the solver's integer sort. Unknown types are not simplified. */
    private boolean isInteger(Expression expression) {
        if (expression instanceof LiteralInt || expression instanceof LiteralChar)
            return true;
        if (expression instanceof Var variable)
            return integerBinders.getOrDefault(variable.getName(), false);
        if (expression instanceof UnaryExpression unary)
            return "-".equals(unary.getOp()) && isInteger(unary.getExpression());
        if (expression instanceof BinaryExpression binary)
            return switch (binary.getOperator()) {
            case "+", "-", "*", "/", "%" -> isInteger(binary.getFirstOperand()) && isInteger(binary.getSecondOperand());
            default -> false;
            };
        if (expression instanceof Ite ite)
            return isInteger(ite.getThen()) && isInteger(ite.getElse());
        return false;
    }

    /**
     * Records direct non-zero premises shaped as x != 0 or 0 != x
     */
    private void addNonZeroExpression(Expression expression, List<Expression> nonZeroExpressions) {
        if (!(expression instanceof BinaryExpression binary) || !"!=".equals(binary.getOperator()))
            return;

        Expression left = binary.getFirstOperand();
        Expression right = binary.getSecondOperand();
        if (isZero(left))
            nonZeroExpressions.add(right.clone());
        if (isZero(right))
            nonZeroExpressions.add(left.clone());
    }

    /**
     * Checks whether a previous premise recorded an expression as non-zero
     */
    private boolean isNonZero(Expression expression, List<Expression> nonZeroExpressions) {
        return nonZeroExpressions.stream().anyMatch(e -> e.equals(expression));
    }

    /**
     * Checks whether an expression is a numeric zero literal
     */
    private boolean isZero(Expression expression) {
        if (expression instanceof LiteralInt literal)
            return literal.getValue() == 0;
        if (expression instanceof LiteralReal literal)
            return literal.getValue() == 0.0;
        return false;
    }

    /**
     * Checks whether an expression is a numeric one literal
     */
    private boolean isOne(Expression expression) {
        if (expression instanceof LiteralInt literal)
            return literal.getValue() == 1;
        if (expression instanceof LiteralReal literal)
            return literal.getValue() == 1.0;
        return false;
    }

    /**
     * Checks whether an expression is unary negation
     */
    private boolean isNegation(Expression expression) {
        return expression instanceof UnaryExpression unary && "-".equals(unary.getOp());
    }

    /**
     * Returns the operand of a unary negation expression
     */
    private Expression negatedExpression(Expression expression) {
        return ((UnaryExpression) expression).getExpression();
    }
}
