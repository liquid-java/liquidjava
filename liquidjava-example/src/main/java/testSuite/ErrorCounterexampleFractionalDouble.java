package testSuite;

import liquidjava.specification.Refinement;

public class ErrorCounterexampleFractionalDouble {

    static void requirePositive(@Refinement("_ > 0.0") double value) {}

    static void probe(@Refinement("_ > -0.5 && _ < -0.125") double value) {
        requirePositive(value); // Expect: Refinement Error
    }
}
