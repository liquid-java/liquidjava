package testSuite;

import liquidjava.specification.Refinement;

public class ErrorIntegerDivision {

    @Refinement("_ > 0")
    int half(@Refinement("_ > 0") int x) {
        return x / 2; // Expect: Refinement Error
    }

    @Refinement("_ == 0 || _ == 1")
    int parity(int x) {
        return x % 2; // Expect: Refinement Error
    }
}
