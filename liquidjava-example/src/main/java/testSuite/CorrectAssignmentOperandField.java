package testSuite;

import liquidjava.specification.Refinement;

@SuppressWarnings("unused")
public class CorrectAssignmentOperandField {
    int f = 0;

    void pos(@Refinement("_ > 0") int v) {
    }

    void m(CorrectAssignmentOperandField other) {
        int a = (this.f = 5);
        pos(a);
        int b = (other.f = 5);
        pos(b);
        boolean z = (other.f = 5) > 0;
        if (z) {
            pos(1);
        }
    }
}
