package liquidjava.api.tests;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import liquidjava.api.CommandLineLauncher;
import liquidjava.diagnostics.Diagnostics;
import liquidjava.diagnostics.errors.LJError;
import liquidjava.diagnostics.errors.RefinementError;

class TestModuloOneDiagnostics {

    private static final Map<Integer, RefinementError> ERRORS = new TreeMap<>();

    @BeforeAll
    static void verify() {
        CommandLineLauncher.launch("../liquidjava-example/src/main/java/testSuite/ErrorModuloOneDiagnostics.java");
        for (LJError error : Diagnostics.getInstance().getErrors())
            ERRORS.put(error.getPosition().getLine(), assertInstanceOf(RefinementError.class, error));
        assertEquals(3, ERRORS.size());
    }

    @Test
    void showsRealRemainderWithRealDivisor() {
        assertEquals("found `d == x % 1.0` but expected `d > 1.0`", message(8));
    }

    @Test
    void showsRealRemainderWithIntegerDivisor() {
        assertEquals("found `d == x % 1` but expected `d > 1.0`", message(12));
    }

    @Test
    void keepsIntegerRemainderSimplification() {
        assertEquals("found `d == 0` but expected `d > 0`", message(16));
    }

    private static String message(int line) {
        return ERRORS.get(line).getMessage().replaceAll("[⁰¹²³⁴⁵⁶⁷⁸⁹]", "");
    }
}
