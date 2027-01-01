package testSuite;

import liquidjava.specification.Refinement;

@SuppressWarnings("unused")
public class ErrorAssignmentOperand {
    void neg(@Refinement("_ < 0") int v) {
    }

    void m(int n) {
        int k;
        boolean w = (k = 4) > 0;
        if (w) {
            neg(k); // Expect: Refinement Error
        }
    }
}
