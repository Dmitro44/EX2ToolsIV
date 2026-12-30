package com.ex2tools.iv.sensor;

import java.util.Arrays;

/**
 * BTHome v2 (service data 0xFCD2), без шифрования.
 *
 * <p>Именно этот формат отдаёт датчик LYWSD03MMC с прошивкой pvvx в режиме
 * BTHome v2: реклама каждые 2.5 с, без привязки ключа. ClimateTest уже
 * поддерживал его; здесь он перенесён в основной климат вместе с MiBeacon.</p>
 */
public final class BTHome {

    private BTHome() {
    }

    public static MiBeacon.Reading parse(byte[] data) {
        if (data == null || data.length < 2) return null;
        MiBeacon.Reading reading = new MiBeacon.Reading();
        reading.raw = data.clone();
        reading.at = System.currentTimeMillis();
        int info = data[0] & 0xff;
        reading.encrypted = (info & 0x01) != 0;
        if (reading.encrypted) {
            reading.error = "encrypted BTHome is not supported";
            return reading;
        }
        if ((info & 0x40) == 0) {
            reading.error = "not BTHome v2 (info=0x" + Integer.toHexString(info) + ")";
            return reading;
        }
        int pos = 1;
        while (pos < data.length) {
            int id = data[pos] & 0xff;
            pos++;
            switch (id) {
                case 0x00: // packet id
                    if (pos + 1 > data.length) return reading;
                    reading.counter = data[pos] & 0xff;
                    pos += 1;
                    break;
                case 0x01: // battery, %
                    if (pos + 1 > data.length) return reading;
                    reading.battery = data[pos] & 0xff;
                    pos += 1;
                    break;
                case 0x02: { // temperature, 0.01 C
                    if (pos + 2 > data.length) return reading;
                    short raw = (short) ((data[pos] & 0xff) | ((data[pos + 1] & 0xff) << 8));
                    reading.tempC = raw / 100f;
                    pos += 2;
                    break;
                }
                case 0x03: { // humidity, 0.01 %
                    if (pos + 2 > data.length) return reading;
                    int raw = (data[pos] & 0xff) | ((data[pos + 1] & 0xff) << 8);
                    reading.humidity = Math.round(raw / 100f);
                    pos += 2;
                    break;
                }
                case 0x2E: // humidity, 1 %
                    if (pos + 1 > data.length) return reading;
                    reading.humidity = data[pos] & 0xff;
                    pos += 1;
                    break;
                case 0x45: { // temperature, 0.1 C
                    if (pos + 2 > data.length) return reading;
                    short raw = (short) ((data[pos] & 0xff) | ((data[pos + 1] & 0xff) << 8));
                    reading.tempC = raw / 10f;
                    pos += 2;
                    break;
                }
                case 0x57: // temperature, 1 C
                    if (pos + 1 > data.length) return reading;
                    reading.tempC = (byte) data[pos];
                    pos += 1;
                    break;
                case 0x0C: // voltage, mV
                case 0x12: // CO2, ppm
                case 0x13: // TVOC
                case 0x14: // moisture, 0.01 %
                case 0x3D: // count16
                case 0x3E: // count32
                    if (pos + 2 > data.length) return reading;
                    pos += 2;
                    break;
                default:
                    // Unknown object length is unknown: stop without losing
                    // values parsed so far.
                    return reading;
            }
        }
        return reading;
    }
}
