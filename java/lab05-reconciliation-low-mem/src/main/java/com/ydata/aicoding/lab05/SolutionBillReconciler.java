package com.ydata.aicoding.lab05;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/**
 * Reference solution for Lab 05 BillReconciler:
 * External Hash Partitioning with SHARD_COUNT = 32.
 * Streams both CSVs extracting only (orderId, amountCents) into 32 shard pairs,
 * reconciles one shard at a time in < 2MB heap, and deletes all temporary shard files.
 */
public class SolutionBillReconciler implements BillReconciler {

    private static final int SHARD_COUNT = 32;
    private static final int READER_BUFFER_CHARS = 32 * 1024;
    private static final int WRITER_BUFFER_CHARS = 8 * 1024;

    @Override
    public ReconcileSummary reconcile(Path platformCsv, Path channelCsv, Path workDir) throws IOException {
        Files.createDirectories(workDir);

        Path[] platformShards = new Path[SHARD_COUNT];
        Path[] channelShards = new Path[SHARD_COUNT];
        for (int i = 0; i < SHARD_COUNT; i++) {
            platformShards[i] = workDir.resolve("p_shard_" + i + ".csv");
            channelShards[i] = workDir.resolve("c_shard_" + i + ".csv");
        }

        try {
            partitionCsv(platformCsv, platformShards);
            partitionCsv(channelCsv, channelShards);

            long matchedCount = 0L;
            long missingInChannelCount = 0L;
            long missingInPlatformCount = 0L;
            long amountMismatchCount = 0L;
            long matchedAmountTotalCents = 0L;

            for (int i = 0; i < SHARD_COUNT; i++) {
                Map<String, Long> platformShardMap = loadShardMap(platformShards[i]);

                try (BufferedReader reader = new BufferedReader(
                        Files.newBufferedReader(channelShards[i], StandardCharsets.UTF_8), READER_BUFFER_CHARS)) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (line.isEmpty()) {
                            continue;
                        }
                        int comma = line.indexOf(',');
                        String orderId = line.substring(0, comma);
                        long channelAmount = Long.parseLong(line.substring(comma + 1));

                        Long platformAmount = platformShardMap.remove(orderId);
                        if (platformAmount == null) {
                            missingInPlatformCount++;
                        } else if (platformAmount.longValue() == channelAmount) {
                            matchedCount++;
                            matchedAmountTotalCents += channelAmount;
                        } else {
                            amountMismatchCount++;
                        }
                    }
                }

                missingInChannelCount += platformShardMap.size();
                platformShardMap.clear();

                // Clean up shard files promptly as each partition finishes
                Files.deleteIfExists(platformShards[i]);
                Files.deleteIfExists(channelShards[i]);
            }

            return new ReconcileSummary(
                    matchedCount,
                    missingInChannelCount,
                    missingInPlatformCount,
                    amountMismatchCount,
                    matchedAmountTotalCents
            );
        } finally {
            for (int i = 0; i < SHARD_COUNT; i++) {
                deleteQuietly(platformShards[i]);
                deleteQuietly(channelShards[i]);
            }
        }
    }

    private void partitionCsv(Path inputCsv, Path[] shardFiles) throws IOException {
        BufferedWriter[] writers = new BufferedWriter[SHARD_COUNT];
        try {
            for (int i = 0; i < SHARD_COUNT; i++) {
                writers[i] = new BufferedWriter(
                        Files.newBufferedWriter(shardFiles[i], StandardCharsets.UTF_8), WRITER_BUFFER_CHARS);
            }

            try (BufferedReader reader = new BufferedReader(
                    Files.newBufferedReader(inputCsv, StandardCharsets.UTF_8), READER_BUFFER_CHARS)) {
                String line;
                boolean firstLine = true;
                while ((line = reader.readLine()) != null) {
                    if (line.isEmpty()) {
                        continue;
                    }
                    if (firstLine) {
                        firstLine = false;
                        if (line.startsWith("orderId,")) {
                            continue;
                        }
                    }
                    int c1 = line.indexOf(',');
                    int c2 = line.indexOf(',', c1 + 1);
                    String orderId = line.substring(0, c1);
                    String amountStr = c2 < 0 ? line.substring(c1 + 1) : line.substring(c1 + 1, c2);

                    int shardIdx = (orderId.hashCode() & Integer.MAX_VALUE) % SHARD_COUNT;
                    BufferedWriter writer = writers[shardIdx];
                    writer.write(orderId);
                    writer.write(',');
                    writer.write(amountStr);
                    writer.newLine();
                }
            }
        } finally {
            IOException firstError = null;
            for (int i = 0; i < SHARD_COUNT; i++) {
                if (writers[i] != null) {
                    try {
                        writers[i].close();
                    } catch (IOException e) {
                        if (firstError == null) {
                            firstError = e;
                        }
                    }
                }
            }
            if (firstError != null) {
                throw firstError;
            }
        }
    }

    private Map<String, Long> loadShardMap(Path shardFile) throws IOException {
        Map<String, Long> map = new HashMap<String, Long>(16384);
        try (BufferedReader reader = new BufferedReader(
                Files.newBufferedReader(shardFile, StandardCharsets.UTF_8), READER_BUFFER_CHARS)) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isEmpty()) {
                    continue;
                }
                int comma = line.indexOf(',');
                String orderId = line.substring(0, comma);
                long amount = Long.parseLong(line.substring(comma + 1));
                map.put(orderId, Long.valueOf(amount));
            }
        }
        return map;
    }

    private void deleteQuietly(Path path) {
        if (path != null) {
            try {
                Files.deleteIfExists(path);
            } catch (IOException ignored) {
                // best-effort cleanup
            }
        }
    }
}
