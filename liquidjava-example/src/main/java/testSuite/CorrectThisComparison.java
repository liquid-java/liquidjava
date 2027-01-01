package testSuite;

import liquidjava.specification.Refinement;

@SuppressWarnings("unused")
public class CorrectThisComparison {
    void pos(@Refinement("_ > 0") int v) {
    }

    void same(CorrectThisComparison other) {
        if (other == this) {
            pos(1);
        }
        if (this == other) {
            pos(1);
        }
        boolean b = other == this;
        if (b) {
            pos(1);
        }
    }
}
