package testSuite;

import java.time.DayOfWeek;

import liquidjava.specification.StateRefinement;
import liquidjava.specification.StateSet;

@SuppressWarnings("unused")
@StateSet({"closed", "open"})
class CorrectSwitchLibraryEnum {
    @StateRefinement(to = "closed(this)")
    CorrectSwitchLibraryEnum() {}

    @StateRefinement(from = "closed(this)", to = "open(this)")
    void open() {}

    @StateRefinement(from = "open(this)", to = "closed(this)")
    void close() {}

    // The if condition and the case label name the same DayOfWeek.MONDAY constant, so inside the case the door is open
    public static void monday(DayOfWeek day) {
        CorrectSwitchLibraryEnum d = new CorrectSwitchLibraryEnum();
        if (day == DayOfWeek.MONDAY)
            d.open();
        switch (day) {
            case MONDAY:
                d.close();
                break;
            default:
                break;
        }
    }

    // The constants of a library enum are distinct, so a case on another constant knows day is not MONDAY
    public static void tuesday(DayOfWeek day) {
        CorrectSwitchLibraryEnum d = new CorrectSwitchLibraryEnum();
        if (day == DayOfWeek.MONDAY)
            d.open();
        switch (day) {
            case TUESDAY:
                d.open();
                break;
            default:
                break;
        }
    }
}
