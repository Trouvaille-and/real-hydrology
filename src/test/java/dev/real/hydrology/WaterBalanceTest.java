package dev.real.hydrology;

public final class WaterBalanceTest {
    public static void main(String[] args) {
        for (int source = 0; source <= 8; source++) {
            for (int destination = 0; destination <= 8; destination++) {
                verify(source, destination, true);
                verify(source, destination, false);
            }
        }
        check(WaterBalance.transfer(8, 0, true) == 8, "gravity drains a full bucket");
        check(WaterBalance.transfer(8, 0, false) == 4, "same-height water equalizes");
        check(WaterBalance.transfer(1, 0, true) == 1, "small amounts still fall");
        check(WaterBalance.transfer(1, 0, false) == 0, "one-unit horizontal gradient is stable");
        System.out.println("Water balance checks passed.");
    }

    private static void verify(int from, int to, boolean down) {
        int moved = WaterBalance.transfer(from, to, down);
        check(moved >= 0 && from - moved >= 0 && to + moved <= 8, "transfer bounds");
        check(from - moved + to + moved == from + to, "conservation");
        if (!down && moved > 0) check(from - moved >= to + moved, "horizontal transfer cannot overshoot");
    }

    private static void check(boolean passed, String message) {
        if (!passed) throw new AssertionError(message);
    }
}
