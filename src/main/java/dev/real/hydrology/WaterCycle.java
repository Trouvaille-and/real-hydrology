package dev.real.hydrology;

final class WaterCycle {
    static final int GRAMS_PER_UNIT = 125_000;
    static final double LATENT_J_PER_GRAM = 2_260;
    static final double HEAT_CAPACITY_J_PER_GRAM = 4.184;

    private WaterCycle() {}

    static double saturation(double kelvin) {
        kelvin = Math.clamp(kelvin, 213.15, 373.15);
        double c = kelvin - 273.15;
        double pressurePa = 610.94 * Math.exp(17.62 * c / (243.12 + c));
        return pressurePa / (461.5 * kelvin) * 1000;
    }

    static double evaporation(double liquid, double waterK, double humidity, double airRoom, double seconds) {
        double rate = 0.05 * (1 - humidity) * Math.max(0, waterK - 273.15);
        return Math.min(liquid, Math.min(Math.max(0, airRoom), rate * seconds));
    }

    static double condensation(double tracked, double ambient, double airK, double surfaceK, double room) {
        double excess = tracked + ambient - saturation(Math.min(airK, surfaceK));
        return Math.min(room, Math.min(tracked, Math.max(0, excess)));
    }
}
