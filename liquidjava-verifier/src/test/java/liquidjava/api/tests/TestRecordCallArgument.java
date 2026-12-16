package liquidjava.api.tests;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import liquidjava.api.CommandLineLauncher;
import liquidjava.diagnostics.Diagnostics;
import liquidjava.diagnostics.errors.LJError;
import liquidjava.diagnostics.errors.RefinementError;

/**
 * Regression test for verifying files that contain a {@code record} alongside a call whose argument is another call
 * (e.g., {@code twice(size())}).
 */
class TestRecordCallArgument {

    @Test
    void recordWithNestedCallArgumentVerifiesWithoutCrashing() {
        CommandLineLauncher.launch("../liquidjava-example/src/main/java/testSuite/CorrectRecordCallArgument.java");
        Diagnostics diagnostics = Diagnostics.getInstance();
        assertFalse(diagnostics.foundError(), diagnostics.getErrorOutput());
        assertTrue(diagnostics.getWarnings().isEmpty(), diagnostics.getWarningOutput());
    }

    @Test
    void recordWithNestedCallArgumentKeepsCallerWrittenArgumentNameInErrors() {
        CommandLineLauncher.launch("../liquidjava-example/src/main/java/testSuite/ErrorRecordCallArgument.java");
        Diagnostics diagnostics = Diagnostics.getInstance();
        assertEquals(1, diagnostics.getErrors().size(), diagnostics.getErrorOutput());
        LJError error = diagnostics.getErrors().iterator().next();
        RefinementError refinementError = assertInstanceOf(RefinementError.class, error);
        assertEquals("found `size() >= 0` but expected `size() > 0`",
                refinementError.getMessage().replaceAll("[⁰¹²³⁴⁵⁶⁷⁸⁹]", ""));
        assertEquals("Counterexample: `size() == 0`",
                refinementError.getCounterexampleStr().replaceAll("[⁰¹²³⁴⁵⁶⁷⁸⁹]", ""));
    }
}
