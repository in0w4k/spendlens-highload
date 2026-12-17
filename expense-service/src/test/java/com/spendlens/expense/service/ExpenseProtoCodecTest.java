package com.spendlens.expense.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.protobuf.CodedOutputStream;
import com.spendlens.events.proto.ExpenseProtoCodec;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExpenseProtoCodecTest {

    @Test
    void roundTripBatchPreservesFieldsAndBeatsJsonSize() throws Exception {
        List<ExpenseProtoCodec.ExpenseProtoItem> items = List.of(
                new ExpenseProtoCodec.ExpenseProtoItem(
                        1, 101L, "user-42", "12000.00", "KZT", "FOOD",
                        "Pizza Express", "Dinner with friends", "4000.00", 1765950000000L
                ),
                new ExpenseProtoCodec.ExpenseProtoItem(
                        1, 102L, "user-42", "1990.00", "KZT", "SUBSCRIPTION",
                        "Spotify", "Monthly plan", "1990.00", 1765950300000L
                )
        );
        ExpenseProtoCodec.ExpenseProtoBatch batch = new ExpenseProtoCodec.ExpenseProtoBatch(1, "user-42", items);

        byte[] protoBytes = ExpenseProtoCodec.encodeBatch(batch);
        ExpenseProtoCodec.ExpenseProtoBatch decoded = ExpenseProtoCodec.decodeBatch(protoBytes);

        assertEquals(1, decoded.schemaVersion());
        assertEquals("user-42", decoded.userId());
        assertEquals(2, decoded.items().size());
        assertEquals("Pizza Express", decoded.items().get(0).merchant());
        assertEquals("1990.00", decoded.items().get(1).amount());

        ObjectMapper mapper = new ObjectMapper();
        byte[] jsonBytes = mapper.writeValueAsBytes(Map.of("schemaVersion", 1, "userId", "user-42", "items", items));
        assertTrue(protoBytes.length < jsonBytes.length);
    }

    @Test
    void forwardCompatibilitySkipsUnknownFields() throws Exception {
        ExpenseProtoCodec.ExpenseProtoItem item = new ExpenseProtoCodec.ExpenseProtoItem(
                1, 55L, "user-1", "2500.00", "KZT", "TRANSPORT",
                "Yandex Go", "Airport ride", "2500.00", 1765951000000L
        );
        byte[] baseBytes = ExpenseProtoCodec.encodeItem(item);

        ByteArrayOutputStream extended = new ByteArrayOutputStream();
        extended.write(baseBytes);
        CodedOutputStream extra = CodedOutputStream.newInstance(extended);
        extra.writeString(99, "future-schema-v2-field");
        extra.flush();

        ExpenseProtoCodec.ExpenseProtoItem decoded = ExpenseProtoCodec.decodeItem(extended.toByteArray());
        assertEquals(55L, decoded.id());
        assertEquals("Yandex Go", decoded.merchant());
        assertEquals("2500.00", decoded.personalShare());
    }
}
