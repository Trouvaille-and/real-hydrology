package dev.real.hydrology;

public enum WaterMode {
    REAL(1), BALANCED(4), LENIENT(1);

    final int recharge;

    WaterMode(int recharge) {
        this.recharge = recharge;
    }
}
