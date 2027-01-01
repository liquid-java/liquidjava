package testSuite;

import liquidjava.specification.Refinement;

@SuppressWarnings("unused")
public class ErrorIncrementExpression {
    void m() {
        int f = 5;
        int x = f++;
        @Refinement("_ == 6")
        int a = x; // Expect: Refinement Error
    }
}
