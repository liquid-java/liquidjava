package testSuite;

import liquidjava.specification.StateRefinement;
import liquidjava.specification.StateSet;

@StateSet({ "ready", "closed" })
public class ErrorFalseStatePreconditionInvocation {

    @StateRefinement(to = "ready(this)")
    public ErrorFalseStatePreconditionInvocation() {}

    @StateRefinement(from = "false")
    public void unsupported() {}

    public static void main(String[] args) {
        ErrorFalseStatePreconditionInvocation resource = new ErrorFalseStatePreconditionInvocation();
        resource.unsupported(); // Expect: State Refinement Error
    }
}
