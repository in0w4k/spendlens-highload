package com.spendlens.events.proto;

import com.google.protobuf.CodedInputStream;
import com.google.protobuf.CodedOutputStream;
import com.google.protobuf.WireFormat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;

public final class ExpenseProtoCodec {

    private ExpenseProtoCodec() {
    }

    public record ExpenseProtoItem(
            int schemaVersion,
            long id,
            String userId,
            String amount,
            String currency,
            String category,
            String merchant,
            String description,
            String personalShare,
            long createdAtEpochMs
    ) {
    }

    public record ExpenseProtoBatch(
            int schemaVersion,
            String userId,
            List<ExpenseProtoItem> items
    ) {
    }

    public static byte[] encodeItem(ExpenseProtoItem item) {
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            CodedOutputStream out = CodedOutputStream.newInstance(baos);
            if (item.schemaVersion() != 0) {
                out.writeInt32(1, item.schemaVersion());
            }
            if (item.id() != 0L) {
                out.writeInt64(2, item.id());
            }
            writeString(out, 3, item.userId());
            writeString(out, 4, item.amount());
            writeString(out, 5, item.currency());
            writeString(out, 6, item.category());
            writeString(out, 7, item.merchant());
            writeString(out, 8, item.description());
            writeString(out, 9, item.personalShare());
            if (item.createdAtEpochMs() != 0L) {
                out.writeInt64(10, item.createdAtEpochMs());
            }
            out.flush();
            return baos.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to encode ExpenseProtoItem", e);
        }
    }

    public static ExpenseProtoItem decodeItem(byte[] data) {
        try {
            CodedInputStream in = CodedInputStream.newInstance(data);
            int schemaVersion = 0;
            long id = 0L;
            String userId = "";
            String amount = "";
            String currency = "";
            String category = "";
            String merchant = "";
            String description = "";
            String personalShare = "";
            long createdAtEpochMs = 0L;

            while (!in.isAtEnd()) {
                int tag = in.readTag();
                if (tag == 0) {
                    break;
                }
                switch (WireFormat.getTagFieldNumber(tag)) {
                    case 1 -> schemaVersion = in.readInt32();
                    case 2 -> id = in.readInt64();
                    case 3 -> userId = in.readString();
                    case 4 -> amount = in.readString();
                    case 5 -> currency = in.readString();
                    case 6 -> category = in.readString();
                    case 7 -> merchant = in.readString();
                    case 8 -> description = in.readString();
                    case 9 -> personalShare = in.readString();
                    case 10 -> createdAtEpochMs = in.readInt64();
                    default -> in.skipField(tag);
                }
            }
            return new ExpenseProtoItem(
                    schemaVersion,
                    id,
                    userId,
                    amount,
                    currency,
                    category,
                    merchant,
                    description,
                    personalShare,
                    createdAtEpochMs
            );
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to decode ExpenseProtoItem", e);
        }
    }

    public static byte[] encodeBatch(ExpenseProtoBatch batch) {
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            CodedOutputStream out = CodedOutputStream.newInstance(baos);
            if (batch.schemaVersion() != 0) {
                out.writeInt32(1, batch.schemaVersion());
            }
            writeString(out, 2, batch.userId());
            if (batch.items() != null) {
                for (ExpenseProtoItem item : batch.items()) {
                    out.writeByteArray(3, encodeItem(item));
                }
            }
            out.flush();
            return baos.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to encode ExpenseProtoBatch", e);
        }
    }

    public static ExpenseProtoBatch decodeBatch(byte[] data) {
        try {
            CodedInputStream in = CodedInputStream.newInstance(data);
            int schemaVersion = 0;
            String userId = "";
            List<ExpenseProtoItem> items = new ArrayList<>();

            while (!in.isAtEnd()) {
                int tag = in.readTag();
                if (tag == 0) {
                    break;
                }
                switch (WireFormat.getTagFieldNumber(tag)) {
                    case 1 -> schemaVersion = in.readInt32();
                    case 2 -> userId = in.readString();
                    case 3 -> items.add(decodeItem(in.readByteArray()));
                    default -> in.skipField(tag);
                }
            }
            return new ExpenseProtoBatch(schemaVersion, userId, List.copyOf(items));
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to decode ExpenseProtoBatch", e);
        }
    }

    private static void writeString(CodedOutputStream out, int fieldNumber, String value) throws IOException {
        if (value != null && !value.isEmpty()) {
            out.writeString(fieldNumber, value);
        }
    }
}
