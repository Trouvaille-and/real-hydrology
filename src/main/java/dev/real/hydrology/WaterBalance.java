package dev.real.hydrology;

final class WaterBalance {
    static final int CAPACITY = 8;

    private WaterBalance() {}

    static int transfer(int from, int to, boolean down) {
        return down ? Math.min(from, CAPACITY - to) : Math.max(0, (from - to) / 2);
    }
}
