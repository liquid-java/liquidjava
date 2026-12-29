package liquidjava.rj_language.opt;

import static liquidjava.utils.VCTestUtils.*;
import org.junit.jupiter.api.Test;

class VCArithmeticSimplificationTest {

    private final VCArithmeticSimplification simplification = new VCArithmeticSimplification();

    @Test
    void simplifiesAdditiveIdentities() {
        assertSimplificationSteps(simplification, vc("x + 0 > 0"), step("x > 0"));
        assertSimplificationSteps(simplification, vc("0 + x > 0"), step("x > 0"));
        assertSimplificationSteps(simplification, vc("x - 0 > 0"), step("x > 0"));
        assertSimplificationSteps(simplification, vc("0 - x > 0"), step("-x > 0"));
    }

    @Test
    void simplifiesNegatedAdditionAndSubtraction() {
        assertSimplificationSteps(simplification, vc("x + -x == 0"), step("0 == 0"));
        assertSimplificationSteps(simplification, vc("-x + x == 0"), step("0 == 0"));
        assertSimplificationSteps(simplification, vc("x - x == 0"), step("0 == 0"));
        assertSimplificationSteps(simplification, vc("--x == x"), step("x == x"));
        assertSimplificationSteps(simplification, vc("x + -y == 0"), step("x - y == 0"));
        assertSimplificationSteps(simplification, vc("x - -y == 0"), step("x + y == 0"));
    }

    @Test
    void simplifiesMultiplicativeIdentities() {
        assertSimplificationSteps(simplification, vc("x * 1 > 0"), step("x > 0"));
        assertSimplificationSteps(simplification, vc("1 * x > 0"), step("x > 0"));
        assertSimplificationSteps(simplification, vc("x * 0 == 0"), step("0 == 0"));
        assertSimplificationSteps(simplification, vc("0 * x == 0"), step("0 == 0"));
        assertSimplificationSteps(simplification, vc("x / 1 > 0"), step("x > 0"));
    }

    @Test
    void moduloOneRequiresKnownIntegerOperands() {
        assertTypedModulo("int", "x % 1 == 0", "0 == 0");
        assertTypedModulo("int", "(x + 2) % 1 == 0", "0 == 0");
        assertTypedModulo("double", "x % 1.0 == 0", "x % 1.0 == 0");
        assertTypedModulo("double", "x % 1 == 0", "x % 1 == 0");
        assertTypedModulo("float", "x % 1 == 0", "x % 1 == 0");
        assertTypedModulo("int", "x % 1.0 == 0", "x % 1.0 == 0");
        assertTypedModulo("int", "(x + 2.5) % 1 == 0", "(x + 2.5) % 1 == 0");
        assertTypedModulo("long", "x % 1 == 0", "x % 1 == 0");
        assertSimplificationSteps(simplification, vc("x % 1 == 0"), step("x % 1 == 0"));
    }

    private static void assertTypedModulo(String type, String expression, String expected) {
        var implication = vc("∀x:" + type + ". true", expression);
        assertSimplificationSteps(new VCArithmeticSimplification(implication), implication, step("true", expected));
    }

    @Test
    void simplifiesGuardedDivisionAndModuloIdentities() {
        assertSimplificationSteps(simplification, vc("x != 0", "0 / x == 0"), step("x != 0", "0 == 0"));
        assertSimplificationSteps(simplification, vc("x != 0", "x / x == 1"), step("x != 0", "1 == 1"));
        assertSimplificationSteps(simplification, vc("0 != x", "x % x == 0"), step("0 != x", "0 == 0"));
    }

    @Test
    void leavesUnguardedDivisionAndModuloIdentitiesUnchanged() {
        assertSimplificationSteps(simplification, vc("0 / x == 0"), step("0 / x == 0"));
        assertSimplificationSteps(simplification, vc("x / x == 1"), step("x / x == 1"));
        assertSimplificationSteps(simplification, vc("x % x == 0"), step("x % x == 0"));
    }

    @Test
    void simplifiesOnlyFirstArithmeticIdentity() {
        assertSimplificationSteps(simplification, vc("x + 0 + 1 > 0"), step("x + 1 > 0"));
    }

    @Test
    void recordsOriginWhenSimplifyingLaterImplication() {
        assertSimplificationSteps(simplification, vc("x > 0", "y + 0 > x"), step("x > 0", "y > x"));
    }
}
