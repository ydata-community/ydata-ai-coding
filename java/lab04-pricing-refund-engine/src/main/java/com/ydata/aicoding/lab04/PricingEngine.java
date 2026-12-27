package com.ydata.aicoding.lab04;

import java.time.Clock;

public interface PricingEngine {
    OrderPricingResult calculate(PricingRequest req, Clock clock);
}
