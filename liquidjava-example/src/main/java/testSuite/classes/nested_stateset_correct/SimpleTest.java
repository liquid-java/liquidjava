package testSuite.classes.nested_stateset_correct;

public class SimpleTest {
    static void ok() {
        Outer.Inner i = new Outer.Inner();
        i.use();
    }
}