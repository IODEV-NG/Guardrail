package test.guardrail.m02;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Random;

/** Minimal DNS wire helpers; no resolver library and no production policy. */
public final class DnsPackets {
    public static final int TYPE_A = 1;
    public static final int TYPE_AAAA = 28;

    private static final Random RANDOM = new Random();

    private DnsPackets() {
    }

    public static byte[] query(String name, int type) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int id = RANDOM.nextInt(0xffff);
        out.write(id >> 8);
        out.write(id);
        out.write(0x01); // standard query, recursion desired
        out.write(0x00);
        out.write(0x00);
        out.write(0x01); // one question
        out.write(0x00);
        out.write(0x00);
        out.write(0x00);
        out.write(0x00);
        out.write(0x00);
        out.write(0x00);
        for (String label : name.split("\\.")) {
            byte[] bytes = label.getBytes(StandardCharsets.US_ASCII);
            out.write(bytes.length);
            out.write(bytes, 0, bytes.length);
        }
        out.write(0);
        out.write(type >> 8);
        out.write(type);
        out.write(0x00);
        out.write(0x01); // IN
        return out.toByteArray();
    }

    public static int qtype(byte[] dns) {
        int[] cursor = new int[] {12};
        skipName(dns, cursor);
        if (cursor[0] + 2 > dns.length) {
            return -1;
        }
        return u16(dns, cursor[0]);
    }

    public static String qname(byte[] dns) {
        int[] cursor = new int[] {12};
        String value = readName(dns, cursor);
        return value == null ? "?" : value;
    }

    public static String summary(byte[] dns) {
        if (dns == null || dns.length < 12) {
            return "INVALID_DNS length=" + (dns == null ? 0 : dns.length);
        }
        int id = u16(dns, 0);
        int flags = u16(dns, 2);
        int qd = u16(dns, 4);
        int an = u16(dns, 6);
        StringBuilder text = new StringBuilder();
        text.append("ID=").append(id)
                .append(" RCODE=").append(flags & 0x0f)
                .append(" ANSWERS=").append(an)
                .append(" QD=").append(qd);
        int[] cursor = new int[] {12};
        for (int i = 0; i < qd; i++) {
            String name = readName(dns, cursor);
            if (cursor[0] + 4 > dns.length) {
                break;
            }
            int type = u16(dns, cursor[0]);
            cursor[0] += 4;
            if (i == 0) {
                text.append(" QNAME=").append(name).append(" QTYPE=").append(type);
            }
        }
        for (int i = 0; i < an; i++) {
            String name = readName(dns, cursor);
            if (cursor[0] + 10 > dns.length) {
                break;
            }
            int type = u16(dns, cursor[0]);
            int rdLength = u16(dns, cursor[0] + 8);
            cursor[0] += 10;
            if (cursor[0] + rdLength > dns.length) {
                break;
            }
            if (type == TYPE_A && rdLength == 4) {
                text.append(" A=").append((dns[cursor[0]] & 0xff)).append('.')
                        .append((dns[cursor[0] + 1] & 0xff)).append('.')
                        .append((dns[cursor[0] + 2] & 0xff)).append('.')
                        .append((dns[cursor[0] + 3] & 0xff));
            } else if (type == TYPE_AAAA && rdLength == 16) {
                text.append(" AAAA=").append(ipv6(dns, cursor[0]));
            }
            if (name == null) {
                break;
            }
            cursor[0] += rdLength;
        }
        return text.toString();
    }

    public static byte[] readTcpMessage(DataInputStream input) throws IOException {
        int high = input.readUnsignedByte();
        int low = input.readUnsignedByte();
        int length = (high << 8) | low;
        if (length <= 0 || length > 65535) {
            throw new IOException("invalid DNS TCP length " + length);
        }
        byte[] message = new byte[length];
        input.readFully(message);
        return message;
    }

    public static String ipv6(byte[] data, int offset) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < 8; i++) {
            if (i > 0) {
                text.append(':');
            }
            text.append(Integer.toHexString(u16(data, offset + i * 2)));
        }
        return text.toString();
    }

    private static void skipName(byte[] dns, int[] cursor) {
        int guard = 0;
        while (cursor[0] < dns.length && guard++ < 256) {
            int length = dns[cursor[0]] & 0xff;
            if (length == 0) {
                cursor[0]++;
                return;
            }
            if ((length & 0xc0) == 0xc0) {
                cursor[0] += 2;
                return;
            }
            cursor[0] += 1 + length;
        }
    }

    private static String readName(byte[] dns, int[] cursor) {
        StringBuilder name = new StringBuilder();
        int guard = 0;
        boolean jumped = false;
        int original = cursor[0];
        while (cursor[0] < dns.length && guard++ < 256) {
            int length = dns[cursor[0]] & 0xff;
            if ((length & 0xc0) == 0xc0) {
                if (cursor[0] + 1 >= dns.length) {
                    return null;
                }
                int pointer = ((length & 0x3f) << 8) | (dns[cursor[0] + 1] & 0xff);
                if (!jumped) {
                    original = cursor[0] + 2;
                    jumped = true;
                }
                cursor[0] = pointer;
                continue;
            }
            if (length == 0) {
                cursor[0]++;
                if (!jumped) {
                    original = cursor[0];
                }
                break;
            }
            if (cursor[0] + 1 + length > dns.length) {
                return null;
            }
            if (name.length() > 0) {
                name.append('.');
            }
            name.append(new String(dns, cursor[0] + 1, length, StandardCharsets.US_ASCII));
            cursor[0] += 1 + length;
        }
        if (jumped) {
            cursor[0] = original;
        }
        return name.toString();
    }

    private static int u16(byte[] data, int offset) {
        return ((data[offset] & 0xff) << 8) | (data[offset + 1] & 0xff);
    }
}
