package ar.fenix52;

import android.hardware.usb.*;
import java.io.IOException;

final class Ftdi implements Capture.Port {
    private final UsbManager manager;
    private final String deviceName;
    private final UsbDeviceConnection connection;
    private final UsbInterface port;
    private UsbEndpoint rx, tx;
    private final byte[] buffer = new byte[4096];

    static boolean matches(UsbDevice device) {
        return device.getVendorId() == 0x0403 && device.getProductId() == 0x6001
                && device.getInterfaceCount() == 1;
    }

    Ftdi(UsbManager manager, UsbDevice device) throws IOException {
        if (!matches(device)) throw new IOException("Нужен кабель FT232R");
        this.manager=manager;
        deviceName=device.getDeviceName();
        port = device.getInterface(0);
        for (int i = 0; i < port.getEndpointCount(); i++) {
            UsbEndpoint ep = port.getEndpoint(i);
            if (ep.getType() != UsbConstants.USB_ENDPOINT_XFER_BULK) continue;
            if (ep.getDirection() == UsbConstants.USB_DIR_IN) rx = ep;
            else tx = ep;
        }
        if (rx == null || tx == null || rx.getMaxPacketSize() != 64)
            throw new IOException("Неверные каналы USB");
        connection = manager.openDevice(device);
        if (connection == null) throw new IOException("Нет доступа к USB");
        try {
            byte[] desc = connection.getRawDescriptors();
            if (desc == null || desc.length < 14 || desc[13] != 6)
                throw new IOException("Версия USB-устройства отличается от FT232R");
            if (!connection.claimInterface(port, true)) throw new IOException("USB занят");
            command(0, 0, 1);     // SIO reset
            command(1, 0x300, 1); // DTR and RTS off
            command(2, 0, 1);     // no flow control
            command(4, 8, 1);     // 8N1, break off
            command(3, 0x4120, 0); // 3 MHz / 288.5 = 10398.61 baud
            command(9, 2, 1);     // latency timer 2 ms
            command(0, 1, 1);
            command(0, 2, 1);
        } catch (IOException | RuntimeException e) {
            connection.close();
            throw e;
        }
    }

    private void command(int request, int value, int index) throws IOException {
        if (connection.controlTransfer(0x40, request, value, index, null, 0, 500) != 0)
            throw new IOException("Ошибка настройки FT232R (" + request + ")");
    }

    public boolean attached() { return manager.getDeviceList().containsKey(deviceName); }

    public void startStream() throws IOException {
        if (connection.bulkTransfer(tx, new byte[]{0x0f, 0x55}, 2, 500) != 2)
            throw new IOException("Не удалось отправить 0F 55");
    }

    public Stream.Packet read() throws IOException {
        int n = connection.bulkTransfer(rx, buffer, buffer.length, 80);
        return n <= 0 ? null : new Stream.Packet(buffer, n, rx.getMaxPacketSize());
    }

    public void close() {
        try { connection.releaseInterface(port); }
        finally { connection.close(); }
    }
}
