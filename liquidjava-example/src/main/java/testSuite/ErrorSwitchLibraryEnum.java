package testSuite;

import java.time.DayOfWeek;

import liquidjava.specification.StateRefinement;
import liquidjava.specification.StateSet;

@SuppressWarnings("unused")
@StateSet({"closed", "open"})
class ErrorSwitchLibraryEnum {
    @StateRefinement(to = "closed(this)")
    ErrorSwitchLibraryEnum() {}

    @StateRefinement(from = "closed(this)", to = "open(this)")
    void open() {}

    @StateRefinement(from = "open(this)", to = "closed(this)")
    void close() {}

    // Inside case TUESDAY the door is still closed, so close() is not allowed
    public static void tuesday(DayOfWeek day) {
        ErrorSwitchLibraryEnum d = new ErrorSwitchLibraryEnum();
        if (day == DayOfWeek.MONDAY)
            d.open();
        switch (day) {
            case TUESDAY:
                d.close(); // Expect: State Refinement Error
                break;
            default:
                break;
        }
    }
}
