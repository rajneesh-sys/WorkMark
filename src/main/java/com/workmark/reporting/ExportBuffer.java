package com.workmark.reporting;

import com.workmark.common.exception.ApiException;
import org.springframework.http.HttpStatus;

import java.io.OutputStream;
import java.util.Arrays;

final class ExportBuffer extends OutputStream {
    private final byte[] bytes;
    private int size;

    ExportBuffer(int maximum) {
        bytes = new byte[maximum];
    }

    @Override
    public void write(int value) {
        ensureCapacity(1);
        bytes[size++] = (byte) value;
    }

    @Override
    public void write(byte[] source, int offset, int length) {
        java.util.Objects.checkFromIndexSize(offset, length, source.length);
        ensureCapacity(length);
        System.arraycopy(source, offset, bytes, size, length);
        size += length;
    }

    int size() { return size; }

    void startTo(OutputStream output) throws java.io.IOException {
        if (size > 0) output.write(bytes, 0, 1);
    }

    void finishTo(OutputStream output) throws java.io.IOException {
        if (size > 1) output.write(bytes, 1, size - 1);
    }

    private void ensureCapacity(int length) {
        if (length > bytes.length - size) {
            throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "Export is too large; narrow the filters");
        }
    }

    void clear() {
        Arrays.fill(bytes, (byte) 0);
        size = 0;
    }
}
