package liquidjava.smt;

import com.microsoft.z3.ArithExpr;
import com.microsoft.z3.ArrayExpr;
import com.microsoft.z3.BoolExpr;
import com.microsoft.z3.Expr;
import com.microsoft.z3.FPExpr;
import com.microsoft.z3.FuncDecl;
import com.microsoft.z3.IntExpr;
import com.microsoft.z3.IntNum;
import com.microsoft.z3.IntSort;
import com.microsoft.z3.Params;
import com.microsoft.z3.RealExpr;
import com.microsoft.z3.RealSort;
import com.microsoft.z3.Solver;
import com.microsoft.z3.Sort;
import com.microsoft.z3.Symbol;
import com.microsoft.z3.Model;
import com.microsoft.z3.FPSort;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import liquidjava.diagnostics.errors.LJError;
import liquidjava.diagnostics.errors.NotFoundError;
import liquidjava.diagnostics.errors.NotFoundError.Kind;
import liquidjava.processor.context.AliasWrapper;
import liquidjava.utils.Pair;
import liquidjava.utils.Utils;
import liquidjava.utils.constants.Formats;
import com.microsoft.z3.enumerations.Z3_sort_kind;

import org.apache.commons.lang3.NotImplementedException;

public class TranslatorToZ3 implements AutoCloseable {

    /**
     * Deterministic work budget of the simple solver. Queries it decides use at most about a thousand units; ones it
     * cannot decide can take millions, and minutes, before it gives up
     */
    private static final int SIMPLE_SOLVER_RLIMIT = 100_000;

    private final com.microsoft.z3.Context z3 = new com.microsoft.z3.Context();
    private final Map<String, Expr<?>> varTranslation = new HashMap<>();
    private final Map<String, List<Expr<?>>> varSuperTypes = new HashMap<>();
    private final Map<String, AliasWrapper> aliasTranslation = new HashMap<>(); // this is not being used
    private final Map<String, FuncDecl<?>> funcTranslation = new HashMap<>();
    private final Map<Sort, FuncDecl<?>> lengthBySort = new HashMap<>();
    private final Map<String, Expr<?>> funcAppTranslation = new HashMap<>();
    private final Map<Expr<?>, String> exprToNameTranslation = new HashMap<>();
    /**
     * Z3 constants for resolved {@code static final} references (e.g. {@code Integer.MAX_VALUE}). Keyed by the dotted
     * symbolic name so the same constant is reused across the query and the binding axiom is emitted once.
     */
    private final Map<String, Expr<?>> staticConstantTranslation = new HashMap<>();
    /**
     * Equality axioms binding each {@link #staticConstantTranslation} entry to its compile-time literal value.
     * Conjoined into every solver built by {@link #makeSolverForExpression} so the constant is always pinned but still
     * appears symbolically in counterexample models.
     */
    private final List<BoolExpr> staticConstantAxioms = new ArrayList<>();
    private final List<BoolExpr> referenceIdentityAxioms = new ArrayList<>();
    private final Set<Set<String>> referenceIdentityPairs = new HashSet<>();

    public TranslatorToZ3(liquidjava.processor.context.Context context) {
        Z3NativeLibraries.deleteUnpackedFiles(); // Z3 is loaded by now, the z3 field is initialized first
        TranslatorContextToZ3.translateVariables(z3, context.getContext(), varTranslation);
        TranslatorContextToZ3.storeVariablesSubtypes(z3, context.getAllVariablesWithSupertypes(), varSuperTypes);
        TranslatorContextToZ3.addAliases(context.getAliases(), aliasTranslation);
        TranslatorContextToZ3.addGhostFunctions(z3, context.getGhosts(), funcTranslation);
        TranslatorContextToZ3.addGhostStates(z3, context.getGhostStates(), funcTranslation);
    }

    public Solver makeSolverForExpression(Expr<?> e) {
        return addToSolver(z3.mkSolver(), e);
    }

    /**
     * A solver for {@code e} without the preprocessing tactics of the default solver, which take most of the time of
     * the small queries the verifier asks. It decides fewer queries and can get stuck on the ones it cannot decide, so
     * it gives up after {@link #SIMPLE_SOLVER_RLIMIT} and an unknown result should be retried with
     * {@link #makeSolverForExpression}
     */
    public Solver makeSimpleSolverForExpression(Expr<?> e) {
        Solver solver = z3.mkSimpleSolver();
        Params params = z3.mkParams();
        params.add("rlimit", SIMPLE_SOLVER_RLIMIT);
        solver.setParameters(params);
        return addToSolver(solver, e);
    }

    @SuppressWarnings("unchecked")
    private Solver addToSolver(Solver solver, Expr<?> e) {
        for (BoolExpr axiom : staticConstantAxioms)
            solver.add(axiom);
        for (BoolExpr axiom : referenceIdentityAxioms)
            solver.add(axiom);
        solver.add((BoolExpr) e);
        return solver;
    }

    /**
     * Extracts the counterexample from the Z3 model
     */
    public Counterexample getCounterexample(Model model) {
        List<Pair<String, String>> assignments = new ArrayList<>();
        // Extract constant variable assignments
        for (FuncDecl<?> decl : model.getDecls()) {
            if (decl.getArity() == 0) {
                Symbol name = decl.getName();
                Expr<?> value = model.getConstInterp(decl);
                Pair<String, String> assignment = new Pair<>(name.toString(), value.toString());
                // Skip values of uninterpreted sorts, and arrays, whose values only Z3 can read
                Z3_sort_kind kind = value.getSort().getSortKind();
                if (kind != Z3_sort_kind.Z3_UNINTERPRETED_SORT && kind != Z3_sort_kind.Z3_ARRAY_SORT)
                    assignments.add(assignment);
            }
        }
        // Extract function application values
        for (Map.Entry<String, Expr<?>> entry : funcAppTranslation.entrySet()) {
            String name = entry.getKey();
            Expr<?> application = entry.getValue();
            Expr<?> value = model.eval(application, true);
            Pair<String, String> assignment = new Pair<>(name, value.toString());
            assignments.add(assignment);
        }
        return new Counterexample(assignments);
    }

    // #####################Literals and Variables#####################
    public Expr<?> makeIntegerLiteral(int value) {
        return z3.mkInt(value);
    }

    public Expr<?> makeLongLiteral(long value) {
        return z3.mkReal(value);
    }

    public Expr<?> makeDoubleLiteral(double value) {
        return z3.mkFP(value, z3.mkFPSort64());
    }

    public Expr<?> makeFloatLiteral(double value) {
        return z3.mkFP(value, z3.mkFPSort64());
    }

    public Expr<?> makeString(String s) {
        return z3.mkString(s);
    }

    public Expr<?> makeBooleanLiteral(boolean value) {
        return z3.mkBool(value);
    }

    private Expr<?> getVariableTranslation(String name) throws LJError {
        if (!varTranslation.containsKey(name))
            throw new NotFoundError(name, Kind.VARIABLE, varTranslation.keySet());
        Expr<?> e = varTranslation.get(name);
        if (e == null)
            e = varTranslation.get(String.format("this#%s", name));
        if (e == null)
            throw new NotFoundError(name, Kind.VARIABLE, varTranslation.keySet());
        return e;
    }

    public Expr<?> makeVariable(String name) throws LJError {
        Expr<?> expr = getVariableTranslation(name); // int[] not in varTranslation
        exprToNameTranslation.put(expr, name); // Track for readable labels
        return expr;
    }

    public Expr<?> makeEnum(String enumTypeName, String enumConstantName) throws LJError {
        String varName = String.format(Formats.ENUM, enumTypeName, enumConstantName);
        return getVariableTranslation(varName);
    }

    /**
     * Declare (or look up) a Z3 constant named {@code Type.CONST} for a resolved Java {@code static final} reference,
     * and emit a single equality axiom binding it to its compile-time literal value. Subsequent calls with the same
     * name reuse the existing constant. The axiom is added to every solver built via {@link #makeSolverForExpression},
     * so the constant always evaluates to its literal value while still appearing symbolically in error messages and
     * counterexample models.
     */
    public Expr<?> makeStaticConstant(String typeName, String constName, Expr<?> literalValue) {
        String name = String.format(Formats.ENUM, typeName, constName);
        Expr<?> cached = staticConstantTranslation.get(name);
        if (cached != null)
            return cached;
        Expr<?> constant = z3.mkConst(name, literalValue.getSort());
        staticConstantTranslation.put(name, constant);
        staticConstantAxioms.add(z3.mkEq(constant, literalValue));
        return constant;
    }

    public Expr<?> makeFunctionInvocation(String name, Expr<?>[] params) throws LJError {
        if (name.equals("addToIndex"))
            return makeStore(params);
        if (name.equals("getFromIndex"))
            return makeSelect(params);
        if (name.equals("length") && params.length == 1)
            return makeLength(params[0]);
        FuncDecl<?> fd = funcTranslation.get(name);
        if (fd == null)
            fd = resolveFunctionDecl(name, params);

        Sort[] s = fd.getDomain();
        for (int i = 0; i < s.length; i++) {
            Expr<?> param = params[i];
            if (!s[i].equals(param.getSort())) {
                // Look if the function type is a supertype of this
                List<Expr<?>> le = varSuperTypes.get(param.toString().replace("|", ""));
                if (le != null)
                    for (Expr<?> e : le)
                        if (e.getSort().equals(s[i]))
                            params[i] = e;
            }
        }
        String label = buildFunctionLabel(name, params);
        Expr<?> app = z3.mkApp(fd, params);
        funcAppTranslation.put(label, app);
        return app;
    }

    /**
     * Applies {@code length} to an array of any element type: the builtin declaration covers {@code int[]} only, so
     * other array sorts get their own overload, declared on first use.
     */
    private Expr<?> makeLength(Expr<?> array) {
        Sort sort = array.getSort();
        FuncDecl<?> fd = funcTranslation.get("length");
        if (!fd.getDomain()[0].equals(sort))
            fd = lengthBySort.computeIfAbsent(sort, s -> z3.mkFuncDecl("length", s, z3.getIntSort()));
        Expr<?> app = z3.mkApp(fd, array);
        funcAppTranslation.put(buildFunctionLabel("length", new Expr<?>[] { array }), app);
        return app;
    }

    /**
     * Gets function declarations when an exact qualified name lookup fails. Tries to match by simple name and number of
     * parameters, preferring an exact qualified-name match if found among candidates; otherwise returns the first
     * compatible candidate and relies on later coercion via var supertypes.
     */
    private FuncDecl<?> resolveFunctionDecl(String name, Expr<?>[] params) throws LJError {
        String simple = Utils.getSimpleName(name);
        FuncDecl<?> candidate = null;
        for (Map.Entry<String, FuncDecl<?>> entry : funcTranslation.entrySet()) {
            String k = entry.getKey();
            String simpleK = Utils.getSimpleName(k);
            if (simple.equals(simpleK)) {
                FuncDecl<?> fTry = entry.getValue();
                Sort[] dom = fTry.getDomain();
                if (dom.length == params.length) {
                    // Prefer exact qualified name match if available
                    if (k.equals(name)) {
                        candidate = fTry;
                        break;
                    }
                    // Otherwise first compatible match
                    candidate = fTry;
                }
            }
        }
        if (candidate != null) {
            return candidate;
        }
        throw new NotFoundError(name, Kind.GHOST, funcTranslation.keySet());
    }

    @SuppressWarnings({ "unchecked", "rawtypes" })
    private Expr<?> makeSelect(Expr<?>[] params) {
        if (params.length == 2 && params[0] instanceof ArrayExpr)
            return z3.mkSelect((ArrayExpr) params[0], params[1]);
        return null;
    }

    @SuppressWarnings({ "unchecked", "rawtypes" })
    private Expr<?> makeStore(Expr<?>[] params) {
        if (params.length == 3 && params[0] instanceof ArrayExpr)
            return z3.mkStore((ArrayExpr) params[0], params[1], params[2]);
        return null;
    }

    // #####################Boolean Operations#####################
    public Expr<?> makeEquals(Expr<?> e1, Expr<?> e2) {
        if (e1 instanceof FPExpr || e2 instanceof FPExpr) {
            FPSort targetSort = commonFPSort(e1, e2);
            return z3.mkFPEq(toFP(e1, targetSort), toFP(e2, targetSort));
        }
        if (e1 instanceof RealExpr || e2 instanceof RealExpr)
            return z3.mkEq(toReal(e1), toReal(e2));
        if (isReference(e1) && isReference(e2))
            addReferenceIdentityAxioms(e1, e2);
        if (!e1.getSort().equals(e2.getSort()) && isReference(e1) && isReference(e2)) {
            Expr<?> view = supertypeView(e2, e1.getSort());
            if (view != null)
                e2 = view;
            else {
                view = supertypeView(e1, e2.getSort());
                if (view != null)
                    e1 = view;
            }
        }
        return z3.mkEq(e1, e2);
    }

    private static boolean isReference(Expr<?> expression) {
        return expression.getSort().getSortKind() == Z3_sort_kind.Z3_UNINTERPRETED_SORT;
    }

    private Expr<?> supertypeView(Expr<?> expression, Sort sort) {
        String name = exprToNameTranslation.get(expression);
        if (name == null)
            return null;
        for (Expr<?> view : varSuperTypes.getOrDefault(name, List.of()))
            if (view.getSort().equals(sort))
                return view;
        return null;
    }

    /**
     * Each reference has separate constants for its Java type views. Identity must agree across every shared view,
     * including under negation: changing the view of an alias cannot change equality or inequality.
     */
    private void addReferenceIdentityAxioms(Expr<?> e1, Expr<?> e2) {
        String name1 = exprToNameTranslation.get(e1);
        String name2 = exprToNameTranslation.get(e2);
        if (name1 == null || name2 == null || name1.equals(name2) || !referenceIdentityPairs.add(Set.of(name1, name2)))
            return;
        Map<Sort, Expr<?>> left = referenceViews(name1, e1);
        Map<Sort, Expr<?>> right = referenceViews(name2, e2);
        BoolExpr identity = null;
        for (Map.Entry<Sort, Expr<?>> view : left.entrySet()) {
            Expr<?> other = right.get(view.getKey());
            if (other == null)
                continue;
            BoolExpr equality = z3.mkEq(view.getValue(), other);
            if (identity == null)
                identity = equality;
            else
                referenceIdentityAxioms.add(z3.mkEq(identity, equality));
        }
    }

    private Map<Sort, Expr<?>> referenceViews(String name, Expr<?> nativeView) {
        Map<Sort, Expr<?>> views = new HashMap<>();
        views.put(nativeView.getSort(), nativeView);
        for (Expr<?> view : varSuperTypes.getOrDefault(name, List.of()))
            if (isReference(view))
                views.put(view.getSort(), view);
        return views;
    }

    @SuppressWarnings({ "unchecked", "rawtypes" })
    public Expr<?> makeLt(Expr<?> e1, Expr<?> e2) {
        if (e1 instanceof FPExpr || e2 instanceof FPExpr) {
            FPSort targetSort = commonFPSort(e1, e2);
            return z3.mkFPLt(toFP(e1, targetSort), toFP(e2, targetSort));
        }
        if (e1 instanceof RealExpr || e2 instanceof RealExpr)
            return z3.mkLt(toReal(e1), toReal(e2));
        return z3.mkLt((ArithExpr) e1, (ArithExpr) e2);
    }

    @SuppressWarnings({ "unchecked", "rawtypes" })
    public Expr<?> makeLtEq(Expr<?> e1, Expr<?> e2) {
        if (e1 instanceof FPExpr || e2 instanceof FPExpr) {
            FPSort targetSort = commonFPSort(e1, e2);
            return z3.mkFPLEq(toFP(e1, targetSort), toFP(e2, targetSort));
        }
        if (e1 instanceof RealExpr || e2 instanceof RealExpr)
            return z3.mkLe(toReal(e1), toReal(e2));
        return z3.mkLe((ArithExpr) e1, (ArithExpr) e2);
    }

    @SuppressWarnings({ "unchecked", "rawtypes" })
    public Expr<?> makeGt(Expr<?> e1, Expr<?> e2) {
        if (e1 instanceof FPExpr || e2 instanceof FPExpr) {
            FPSort targetSort = commonFPSort(e1, e2);
            return z3.mkFPGt(toFP(e1, targetSort), toFP(e2, targetSort));
        }
        if (e1 instanceof RealExpr || e2 instanceof RealExpr)
            return z3.mkGt(toReal(e1), toReal(e2));
        return z3.mkGt((ArithExpr) e1, (ArithExpr) e2);
    }

    @SuppressWarnings({ "unchecked", "rawtypes" })
    public Expr<?> makeGtEq(Expr<?> e1, Expr<?> e2) {
        if (e1 instanceof FPExpr || e2 instanceof FPExpr) {
            FPSort targetSort = commonFPSort(e1, e2);
            return z3.mkFPGEq(toFP(e1, targetSort), toFP(e2, targetSort));
        }
        if (e1 instanceof RealExpr || e2 instanceof RealExpr)
            return z3.mkGe(toReal(e1), toReal(e2));
        return z3.mkGe((ArithExpr) e1, (ArithExpr) e2);
    }

    public Expr<?> makeImplies(Expr<?> e1, Expr<?> e2) {
        return z3.mkImplies((BoolExpr) e1, (BoolExpr) e2);
    }

    public Expr<?> makeBiconditional(Expr<?> eval, Expr<?> eval2) {
        return z3.mkIff((BoolExpr) eval, (BoolExpr) eval2);
    }

    public Expr<?> makeAnd(Expr<?> eval, Expr<?> eval2) {
        return z3.mkAnd((BoolExpr) eval, (BoolExpr) eval2);
    }

    public Expr<?> mkNot(Expr<?> e1) {
        return z3.mkNot((BoolExpr) e1);
    }

    public Expr<?> makeOr(Expr<?> eval, Expr<?> eval2) {
        return z3.mkOr((BoolExpr) eval, (BoolExpr) eval2);
    }

    // ##################### Unary Operations #####################
    @SuppressWarnings({ "unchecked", "rawtypes" })
    public Expr<?> makeMinus(Expr<?> eval) {
        if (eval instanceof FPExpr)
            return z3.mkFPNeg((FPExpr) eval);
        return z3.mkUnaryMinus((ArithExpr) eval);
    }

    // #####################Arithmetic Operations#####################
    @SuppressWarnings({ "unchecked", "rawtypes" })
    public Expr<?> makeAdd(Expr<?> eval, Expr<?> eval2) {
        if (eval instanceof FPExpr || eval2 instanceof FPExpr) {
            FPSort targetSort = commonFPSort(eval, eval2);
            return z3.mkFPAdd(z3.mkFPRoundNearestTiesToEven(), toFP(eval, targetSort), toFP(eval2, targetSort));
        }
        if (eval instanceof RealExpr || eval2 instanceof RealExpr)
            return z3.mkAdd(toReal(eval), toReal(eval2));
        return z3.mkAdd((ArithExpr) eval, (ArithExpr) eval2);
    }

    @SuppressWarnings({ "unchecked", "rawtypes" })
    public Expr<?> makeSub(Expr<?> eval, Expr<?> eval2) {
        if (eval instanceof FPExpr || eval2 instanceof FPExpr) {
            FPSort targetSort = commonFPSort(eval, eval2);
            return z3.mkFPSub(z3.mkFPRoundNearestTiesToEven(), toFP(eval, targetSort), toFP(eval2, targetSort));
        }
        if (eval instanceof RealExpr || eval2 instanceof RealExpr)
            return z3.mkSub(toReal(eval), toReal(eval2));
        return z3.mkSub((ArithExpr) eval, (ArithExpr) eval2);
    }

    @SuppressWarnings({ "unchecked", "rawtypes" })
    public Expr<?> makeMul(Expr<?> eval, Expr<?> eval2) {
        if (eval instanceof FPExpr || eval2 instanceof FPExpr) {
            FPSort targetSort = commonFPSort(eval, eval2);
            return z3.mkFPMul(z3.mkFPRoundNearestTiesToEven(), toFP(eval, targetSort), toFP(eval2, targetSort));
        }
        if (eval instanceof RealExpr || eval2 instanceof RealExpr)
            return z3.mkMul(toReal(eval), toReal(eval2));
        return z3.mkMul((ArithExpr) eval, (ArithExpr) eval2);
    }

    public Expr<?> makeDiv(Expr<?> eval, Expr<?> eval2) {
        if (eval instanceof FPExpr || eval2 instanceof FPExpr) {
            FPSort targetSort = commonFPSort(eval, eval2);
            return z3.mkFPDiv(z3.mkFPRoundNearestTiesToEven(), toFP(eval, targetSort), toFP(eval2, targetSort));
        }
        if (eval instanceof RealExpr || eval2 instanceof RealExpr)
            return makeLongDiv(toReal(eval), toReal(eval2));
        return makeJavaDiv((IntExpr) eval, (IntExpr) eval2);
    }

    public Expr<?> makeMod(Expr<?> eval, Expr<?> eval2) {
        if (eval instanceof FPExpr || eval2 instanceof FPExpr) {
            FPSort targetSort = commonFPSort(eval, eval2);
            return z3.mkFPRem(toFP(eval, targetSort), toFP(eval2, targetSort));
        }
        if (eval instanceof RealExpr || eval2 instanceof RealExpr) {
            RealExpr a = toReal(eval), b = toReal(eval2);
            return z3.mkSub(a, z3.mkMul(b, makeLongDiv(a, b)));
        }
        return makeJavaMod((IntExpr) eval, (IntExpr) eval2);
    }

    /**
     * Java's integer division, which rounds toward zero. Z3's is Euclidean (its remainder is never negative), which
     * only differs from Java's when the dividend is negative and the division is not exact: then Java's quotient is one
     * step closer to zero
     */
    private Expr<IntSort> makeJavaDiv(IntExpr a, IntExpr b) {
        ArithExpr<IntSort> quotient = z3.mkDiv(a, b);
        ArithExpr<IntSort> towardZero = z3.mkAdd(quotient, z3.mkITE(isPositive(b), z3.mkInt(1), z3.mkInt(-1)));
        return z3.mkITE(euclideanIsJava(a, b), quotient, towardZero);
    }

    /**
     * Java's integer remainder, which has the sign of the dividend. Z3's is never negative, so when the dividend is
     * negative and the division is not exact Java's remainder is Z3's minus the divisor's absolute value
     */
    private Expr<IntSort> makeJavaMod(IntExpr a, IntExpr b) {
        IntExpr remainder = z3.mkMod(a, b);
        Expr<IntSort> dividendSigned = z3.mkITE(isPositive(b), z3.mkSub(remainder, b), z3.mkAdd(remainder, b));
        return z3.mkITE(euclideanIsJava(a, b), remainder, dividendSigned);
    }

    /**
     * Java's division of longs, which are reals: the real quotient rounded toward zero. Unlike converting the operands
     * to integers first, it keeps the quotient's sign when the solver picks non-integral values for them
     */
    private RealExpr makeLongDiv(RealExpr a, RealExpr b) {
        ArithExpr<RealSort> quotient = z3.mkDiv(a, b);
        RealExpr down = z3.mkInt2Real(z3.mkReal2Int(quotient));
        RealExpr up = z3.mkInt2Real(z3.mkReal2Int(z3.mkUnaryMinus(quotient)));
        return (RealExpr) z3.mkITE(z3.mkGe(quotient, z3.mkReal(0)), down, z3.mkUnaryMinus(up));
    }

    private BoolExpr euclideanIsJava(IntExpr a, IntExpr b) {
        return z3.mkOr(z3.mkGe(a, z3.mkInt(0)), z3.mkEq(z3.mkMod(a, b), z3.mkInt(0)));
    }

    private BoolExpr isPositive(IntExpr e) {
        return z3.mkGt(e, z3.mkInt(0));
    }

    private RealExpr toReal(Expr<?> e) {
        if (e instanceof RealExpr)
            return (RealExpr) e;
        if (e instanceof IntExpr)
            return z3.mkInt2Real((IntExpr) e);
        throw new NotImplementedException();
    }

    private IntExpr toInt(Expr<?> e) {
        if (e instanceof IntExpr)
            return (IntExpr) e;
        if (e instanceof RealExpr)
            return z3.mkReal2Int((RealExpr) e);
        throw new NotImplementedException();
    }

    private FPSort commonFPSort(Expr<?> e1, Expr<?> e2) {
        return z3.mkFPSort64();
    }

    private FPExpr toFP(Expr<?> e, FPSort targetSort) {
        if (e instanceof FPExpr f) {
            if (f.getSort().equals(targetSort)) {
                return f;
            }
            return z3.mkFPToFP(z3.mkFPRoundNearestTiesToEven(), f, targetSort);
        }

        if (e instanceof IntExpr || e instanceof RealExpr) {
            RealExpr real = e instanceof IntExpr ? z3.mkInt2Real((IntExpr) e) : (RealExpr) e;

            return z3.mkFPToFP(z3.mkFPRoundNearestTiesToEven(), real, targetSort);
        }

        throw new NotImplementedException();
    }

    public Expr<?> makeIte(Expr<?> c, Expr<?> t, Expr<?> e) {
        if (c instanceof BoolExpr)
            return z3.mkITE((BoolExpr) c, t, e);
        throw new RuntimeException("Condition is not a boolean expression");
    }

    private String buildFunctionLabel(String functionName, Expr<?>[] params) {
        String simpleName = Utils.getSimpleName(functionName);
        String argsString = Arrays.stream(params).map(p -> exprToNameTranslation.getOrDefault(p, p.toString()))
                .collect(Collectors.joining(", "));
        return simpleName + "(" + argsString + ")";
    }

    @Override
    public void close() throws Exception {
        z3.close();
    }
}
