package testSuite;

import liquidjava.specification.StateRefinement;
import liquidjava.specification.StateSet;

@StateSet({ "ready", "closed" })
public class CorrectFalseStatePrecondition {

    @StateRefinement(to = "ready(this)")
    public CorrectFalseStatePrecondition() {}

    @StateRefinement(from = "false")
    public void unsupported() {}

    public static void main(String[] args) {
        new CorrectFalseStatePrecondition();
    }
}
