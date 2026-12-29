package ar.fenix52;

import java.io.IOException;
import java.util.Arrays;

// Frame boundaries and continuity follow LiveStream.cs. No checksum on this link.
final class Stream {
    private final byte[] data = new byte[92];
    private int length;
    private boolean escape, collecting;
    int frames, rejected, consecutive;

    void reset() {
        escape = collecting = false;
        length = consecutive = 0;
    }

    byte[] feed(int value) {
        value &= 255;
        if (escape) {
            escape = false;
            if (value == 0) {
                byte[] frame = null;
                if (collecting && length == data.length) {
                    frame = data.clone();
                    frames++;
                    consecutive++;
                } else if (collecting) {
                    rejected++;
                    consecutive = 0;
                }
                collecting = true;
                length = 0;
                return frame;
            }
            if (value != 255) {
                if (collecting) rejected++;
                reset();
                return null;
            }
        } else if (value == 255) {
            escape = true;
            return null;
        }
        if (collecting) {
            if (length == data.length) {
                rejected++;
                reset();
            } else data[length++] = (byte)value;
        }
        return null;
    }

    // Two independent windows of five frames before handing off to the live parser.
    static final class Entry {
        final Stream parser = new Stream();
        int windows;
        boolean confirmed, requested;
        long last = -1;

        void gap() {
            parser.reset();
            if (!confirmed) windows = 0;
            last = -1;
        }

        void tick(long ms) {
            if (last >= 0 && ms - last > 3000) gap();
        }

        boolean requestNeeded() {
            if (confirmed || requested || parser.frames != 0) return false;
            requested = true;
            return true;
        }

        byte[] feed(int value, long ms) {
            byte[] frame = parser.feed(value);
            if (frame == null) return null;
            last = ms;
            if (!confirmed) {
                if (parser.consecutive == 5) {
                    confirmed = ++windows == 2;
                    parser.reset();
                }
                return null;
            }
            return parser.consecutive >= 2 ? frame : null;
        }
    }

    // Every FTDI USB packet, including an empty heartbeat, has two status bytes.
    static final class Packet {
        final byte[] bytes;
        final int errors;
        Packet(byte[] usb, int n, int packetSize) throws IOException {
            if (packetSize < 3 || n < 2 || n > usb.length) throw new IOException("Длина пакета FTDI");
            int count = 0, status = 0;
            byte[] result = new byte[n];
            for (int i = 0; i < n; i += packetSize) {
                int len = Math.min(packetSize, n - i);
                if (len < 2) throw new IOException("Обрыв пакета FTDI");
                status |= usb[i+1] & 0x1e;
                System.arraycopy(usb, i+2, result, count, len-2);
                count += len-2;
            }
            bytes = Arrays.copyOf(result, count);
            errors = status;
        }
    }
}
