package testSuite;

import liquidjava.specification.Refinement;

@SuppressWarnings("unused")
public class CorrectAssignmentOperand {
    void pos(@Refinement("_ > 0") int v) {
    }

    void m(int n) {
        int k;
        boolean z = (k = n) > 0;
        if (z) {
            pos(k);
            pos(1);
        }
        int m = (k = 5);
        pos(m);
        int q = (k += 2);
        pos(q);
    }
}
