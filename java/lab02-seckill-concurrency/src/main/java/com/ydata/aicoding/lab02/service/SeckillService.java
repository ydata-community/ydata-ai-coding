package com.ydata.aicoding.lab02.service;

import com.ydata.aicoding.lab02.domain.SeckillResult;

public interface SeckillService {

    void initStock(String skuId, int stock);

    SeckillResult seckill(String requestId, String userId, String skuId);

    int getAvailableStock(String skuId);

    int countOrders(String skuId);
}
