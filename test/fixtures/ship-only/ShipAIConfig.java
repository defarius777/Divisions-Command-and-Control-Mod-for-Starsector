package com.fs.starfarer.api.combat;

/** Isolated test classpath only: API shape without the no-argument constructor. */
public final class ShipAIConfig {
    public ShipAIConfig(ShipAPI ship) {
        if (Boolean.getBoolean("divisionai.test.rejectNullShip") && ship == null) {
            throw new IllegalArgumentException("ship required");
        }
    }
}
