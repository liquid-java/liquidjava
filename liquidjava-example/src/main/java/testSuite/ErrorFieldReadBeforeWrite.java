package testSuite;

import liquidjava.specification.Refinement;

// #565: a value read from a field is the field's value when it is read, not its later values
public class ErrorFieldReadBeforeWrite {
    int f;
    boolean b;

    void copy() {
        int y = f;
        f = 5;
        @Refinement("_ == 5")
        int k = y; // Expect: Refinement Error
    }

    void conditional() {
        @Refinement("_ > 0")
        int k = f > 0 ? (f = -1) : 1; // Expect: Refinement Error
    }

    void loop(int n) {
        f = 0;
        while (n > 0) {
            @Refinement("_ == 0")
            int k = f; // Expect: Refinement Error
            f = 1;
            n--;
        }
    }

    void negate() {
        b = true;
        b = !b;
        @Refinement("_ == true")
        boolean k = b; // Expect: Refinement Error
    }
}
