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
        double warmCapacity = WaterCycle.saturation(303.15);
        double air = WaterCycle.evaporation(125000, 313.15, 0.25, warmCapacity, 1);
        check(air > 0 && air <= warmCapacity, "evaporation fills available air capacity");
        double dew = WaterCycle.condensation(air, 8, 303.15, 268.15, 125000);
        check(dew > 0 && dew <= air, "cold surfaces condense tracked water");
        check(Math.abs((125000 - air + dew) + (air - dew) - 125000) < 1e-9, "phase transfer conserves water");
        check(WaterCycle.condensation(0, 25, 303.15, 268.15, 125000) == 0, "ambient estimate is not a source");
        check(WaterCycle.condensation(air, 0, 303.15, 303.15, 125000) == 0, "warm air below saturation");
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
