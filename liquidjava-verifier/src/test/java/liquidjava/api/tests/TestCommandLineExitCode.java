package liquidjava.api.tests;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.Test;

import liquidjava.api.CommandLineLauncher;

/** The command line exit status must tell a failed verification from a passing one (#562). */
public class TestCommandLineExitCode {

    private static final String TEST_SUITE = "../liquidjava-example/src/main/java/testSuite/";

    @Test
    public void verificationErrorExitsWithNonZeroStatus() {
        assertEquals(1, CommandLineLauncher.run(TEST_SUITE + "ErrorSimpleAssignment.java"));
    }

    @Test
    public void passingVerificationExitsWithZeroStatus() {
        assertEquals(0, CommandLineLauncher.run(TEST_SUITE + "CorrectSimpleAssignment.java"));
    }

    @Test
    public void missingPathExitsWithNonZeroStatus() {
        assertEquals(1, CommandLineLauncher.run(TEST_SUITE + "DoesNotExist.java"));
    }

    @Test
    public void errorFromEarlierRunDoesNotLeakIntoPassingRun() {
        assertEquals(1, CommandLineLauncher.run(TEST_SUITE + "ErrorSimpleAssignment.java"));
        assertEquals(0, CommandLineLauncher.run(TEST_SUITE + "CorrectSimpleAssignment.java"));
    }
}
