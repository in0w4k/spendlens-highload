package com.spendlens.expense.dto;

public record EncodingBenchmarkResponse(
        int recordCount,
        int jsonBytes,
        int protobufBytes,
        double compressionRatioPercent,
        double jsonSerializeMs,
        double protobufSerializeMs
) {
}
