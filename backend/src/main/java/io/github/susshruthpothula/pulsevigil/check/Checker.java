package io.github.susshruthpothula.pulsevigil.check;

import io.github.susshruthpothula.pulsevigil.monitor.MonitorType;

/**
 * Runs one kind of check. There is one implementation per monitor type.
 */
public interface Checker {

    MonitorType type();

    CheckOutcome check(CheckJob job);
}
