package testSuite;

import liquidjava.specification.StateRefinement;
import liquidjava.specification.StateSet;

@StateSet({ "ready", "closed" })
public class ErrorFalseStatePostcondition {

    @StateRefinement(to = "ready(this)")
    public ErrorFalseStatePostcondition() {}

    @StateRefinement(to = "false") // Expect: State Conflict Error
    public void transition() {}
}
