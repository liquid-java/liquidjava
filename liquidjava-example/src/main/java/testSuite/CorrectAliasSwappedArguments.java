package testSuite;

import liquidjava.specification.Refinement;
import liquidjava.specification.RefinementAlias;

@RefinementAlias("Below(int a, int b) { a < b }")
public class CorrectAliasSwappedArguments {

    static void need(int a, int b, @Refinement("Below(b, a)") int unused) {
    }

    static void needNested(int a, int b, @Refinement("Below(b, a) && _ > 0") int unused) {
    }

    static void run() {
        need(5, 3, 0);
        needNested(5, 3, 1);
    }
}
