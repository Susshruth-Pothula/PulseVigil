package io.github.susshruthpothula.pulsevigil.check;

import io.github.susshruthpothula.pulsevigil.monitor.MonitorType;

public interface Checker {

    MonitorType type();

    CheckOutcome check(CheckJob job);
}
