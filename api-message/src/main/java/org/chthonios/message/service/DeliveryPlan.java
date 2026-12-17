package org.chthonios.message.service;

import org.chthonios.message.spi.Delivery;

import java.util.List;

/** Only the planner creates units. Each immutable delivery captures its explicit request context. */
public final class DeliveryPlan {
    record Unit(int ordinal, String transport, String provider, String target, Delivery delivery) {
        @Override public String toString() { return "Unit[" + ordinal + "]"; }
    }

    private final List<Unit> units;

    DeliveryPlan(List<Unit> units) {
        this.units = List.copyOf(units);
    }

    List<Unit> units() { return units; }
}
