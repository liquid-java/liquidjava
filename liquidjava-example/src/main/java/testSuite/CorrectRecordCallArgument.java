package testSuite;

public class CorrectRecordCallArgument {
    record Point(int x, int y) {}

    static int twice(int n) {
        return 2 * n;
    }

    static int size() {
        return 3;
    }

    static int f() {
        return twice(size());
    }
}
