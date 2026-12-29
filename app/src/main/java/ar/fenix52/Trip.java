package ar.fenix52;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;

final class Trip {
    final ArrayList<byte[]> frames = new ArrayList<>();
    final ArrayList<Long> times = new ArrayList<>();
    int rejected;

    static Trip open(File file) throws IOException {
        try (ZipFile z = new ZipFile(file)) {
            Enumeration<? extends ZipEntry> entries = z.entries();
            ZipEntry found = null;
            while (entries.hasMoreElements()) {
                ZipEntry e = entries.nextElement();
                if (e.getName().endsWith("/live-10400.csv") || e.getName().equals("live-10400.csv")) {
                    if (found == null || e.getSize() > found.getSize()) found = e;
                }
            }
            if (found == null) throw new IOException("В ZIP нет записи потока");
            if (found.getSize() > 64L*1024*1024) throw new IOException("Запись больше 64 МБ");
            Trip trip = new Trip();
            Stream parser = new Stream();
            CRC32 crc = new CRC32();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                    new CheckedInputStream(new Limited(z.getInputStream(found)), crc), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.isEmpty()) continue;
                    if (line.contains("LINE_ERROR") || line.contains("RX_UNTRUSTED")) parser.reset();
                    int split = line.indexOf(',');
                    if (split < 1 || !line.startsWith(",RX,",split)) continue;
                    double time = Double.parseDouble(line.substring(0, split));
                    if (!Double.isFinite(time) || time < 0 || time > 1e10) throw new IOException("Ошибка времени");
                    int high = -1;
                    for (int i=split+4; i<line.length(); i++) {
                        char ch = line.charAt(i);
                        if (ch == ' ') continue;
                        int digit = Character.digit(ch,16);
                        if (digit < 0) throw new IOException("Ошибка HEX в записи");
                        if (high < 0) { high = digit; continue; }
                        byte[] frame = parser.feed(high*16 + digit);
                        high = -1;
                        if (frame == null) continue;
                        if (trip.frames.size() >= 100000) throw new IOException("Слишком длинная поездка");
                        trip.frames.add(frame);
                        trip.times.add(Math.round(time));
                    }
                    if (high >= 0) throw new IOException("Неполный байт");
                }
            }
            if (crc.getValue() != found.getCrc()) throw new IOException("Повреждён ZIP");
            trip.rejected = parser.rejected;
            if (trip.frames.size() < 2) throw new IOException("Недостаточно полных кадров");
            return trip;
        }
    }

    static final class Limited extends FilterInputStream {
        long left = 64L*1024*1024;
        Limited(InputStream in) { super(in); }
        public int read(byte[] bytes,int offset,int length) throws IOException {
            int n = super.read(bytes,offset,length);
            if (n > 0 && (left -= n) < 0) throw new IOException("Превышен размер записи");
            return n;
        }
    }
}
