package testSuite;

import liquidjava.specification.Refinement;

@SuppressWarnings("unused")
public class ErrorModuloOneDiagnostics {
    void realDivisor(double x) {
        @Refinement("_ > 1.0") double d = x % 1.0; // Expect: Refinement Error
    }

    void integerDivisor(double x) {
        @Refinement("_ > 1.0") double d = x % 1; // Expect: Refinement Error
    }

    void integerOperands(int x) {
        @Refinement("_ > 0") int d = x % 1; // Expect: Refinement Error
    }
}
