package testSuite;

import liquidjava.specification.Refinement;

public class ErrorRecordCallArgument {
    record Point(int x, int y) {}

    static int positive(@Refinement("_ > 0") int n) {
        return n;
    }

    @Refinement("_ >= 0")
    static int size() {
        return 0;
    }

    static int f() {
        return positive(size()); // Expect: Refinement Error
    }
}
