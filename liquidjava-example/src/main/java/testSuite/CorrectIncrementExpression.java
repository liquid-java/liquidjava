package testSuite;

import liquidjava.specification.Refinement;

@SuppressWarnings("unused")
public class CorrectIncrementExpression {
    int f = 5;

    void m() {
        int f = 5;
        int x = f++;
        @Refinement("_ == 5")
        int a = x; // x is the old value of f
        @Refinement("_ == 6")
        int a2 = f;
        int y = ++f;
        @Refinement("_ == 7")
        int b = y; // y is the new value of f
        int z = f--;
        @Refinement("_ == 7")
        int c = z;
        int w = --f;
        @Refinement("_ == 5")
        int d = w;
        int p = this.f++;
        @Refinement("_ == 5")
        int e = p;
        int q = ++this.f;
        @Refinement("_ == 7")
        int g = q;
    }
}
