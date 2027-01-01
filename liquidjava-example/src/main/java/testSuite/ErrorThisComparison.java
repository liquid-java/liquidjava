package testSuite;

import liquidjava.specification.Refinement;

@SuppressWarnings("unused")
public class ErrorThisComparison {
    void zero(@Refinement("_ == 0") int v) {
    }

    void same(ErrorThisComparison other, @Refinement("_ < 0") int n) {
        if (other == this) {
            zero(n); // Expect: Refinement Error
        }
    }
}
