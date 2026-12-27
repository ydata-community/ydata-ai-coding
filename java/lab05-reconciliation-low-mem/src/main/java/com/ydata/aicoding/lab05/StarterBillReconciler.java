package com.ydata.aicoding.lab05;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Naive AI-generated starter implementation:
 * BUG: Loads BOTH entire CSV files into memory via Files.readAllLines and retains full raw lines
 * (including ~220-char remark columns) in two HashMaps -> triggers OutOfMemoryError under -Xmx128m.
 */
public class StarterBillReconciler implements BillReconciler {

    @Override
    public ReconcileSummary reconcile(Path platformCsv, Path channelCsv, Path workDir) throws IOException {
        List<String> platformLines = Files.readAllLines(platformCsv, StandardCharsets.UTF_8);
        List<String> channelLines = Files.readAllLines(channelCsv, StandardCharsets.UTF_8);

        Map<String, String> platformMap = new HashMap<String, String>(platformLines.size());
        for (int i = 0; i < platformLines.size(); i++) {
            String line = platformLines.get(i);
            if (line.isEmpty() || (i == 0 && line.startsWith("orderId,"))) {
                continue;
            }
            int firstComma = line.indexOf(',');
            String orderId = line.substring(0, firstComma);
            platformMap.put(orderId, line);
        }

        Map<String, String> channelMap = new HashMap<String, String>(channelLines.size());
        for (int i = 0; i < channelLines.size(); i++) {
            String line = channelLines.get(i);
            if (line.isEmpty() || (i == 0 && line.startsWith("orderId,"))) {
                continue;
            }
            int firstComma = line.indexOf(',');
            String orderId = line.substring(0, firstComma);
            channelMap.put(orderId, line);
        }

        long matchedCount = 0L;
        long missingInChannelCount = 0L;
        long missingInPlatformCount = 0L;
        long amountMismatchCount = 0L;
        long matchedAmountTotalCents = 0L;

        for (Map.Entry<String, String> entry : platformMap.entrySet()) {
            String orderId = entry.getKey();
            String channelLine = channelMap.get(orderId);
            if (channelLine == null) {
                missingInChannelCount++;
            } else {
                long pAmount = parseAmount(entry.getValue());
                long cAmount = parseAmount(channelLine);
                if (pAmount == cAmount) {
                    matchedCount++;
                    matchedAmountTotalCents += pAmount;
                } else {
                    amountMismatchCount++;
                }
            }
        }

        for (String orderId : channelMap.keySet()) {
            if (!platformMap.containsKey(orderId)) {
                missingInPlatformCount++;
            }
        }

        return new ReconcileSummary(
                matchedCount,
                missingInChannelCount,
                missingInPlatformCount,
                amountMismatchCount,
                matchedAmountTotalCents
        );
    }

    private long parseAmount(String line) {
        int c1 = line.indexOf(',');
        int c2 = line.indexOf(',', c1 + 1);
        String amountStr = c2 < 0 ? line.substring(c1 + 1) : line.substring(c1 + 1, c2);
        return Long.parseLong(amountStr);
    }
}
