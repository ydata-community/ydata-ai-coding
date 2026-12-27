package com.ydata.aicoding.lab04;

import java.util.Map;

public interface RefundCalculator {
    RefundResult calculateRefund(OrderPricingResult order,
                                 Map<String, Long> alreadyRefundedBySku,
                                 RefundRequest request);
}
