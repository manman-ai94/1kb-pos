package cn.iocoder.yudao.module.bar.service;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * 零外部依赖的 ISO/IEC 18004 二维码点阵编码器（Byte 模式，容错等级 M，支持 Version 1–10，最高可编码 213 字节）。
 * 用于后端批量打包桌台码 ZIP 且未配置微信小程序码时，生成与前端 qr.ts 完全等价的纯白底高对比二维码。
 */
final class SimpleQrEncoder {

    private SimpleQrEncoder() {}

    // Version 1..10, ECC level M: { totalCodewords, ecCodewordsPerBlock, numBlocks }
    // Reference: ISO/IEC 18004 Table 9 (ECC Level M)
    // For versions with two block groups (v5..v10): { totalCW, ecPerBlock, g1Blocks, g1DataCW, g2Blocks, g2DataCW }
    private static final int[][] VER_M = {
            null,
            { 26, 10, 1, 16, 0, 0 },   // V1:  21x21, data 16
            { 44, 16, 1, 28, 0, 0 },   // V2:  25x25, data 28
            { 70, 26, 1, 44, 0, 0 },   // V3:  29x29, data 44
            { 100, 18, 2, 32, 0, 0 },  // V4:  33x33, data 64
            { 134, 24, 2, 43, 0, 0 },  // V5:  37x37, data 86
            { 172, 16, 4, 27, 0, 0 },  // V6:  41x41, data 108
            { 196, 18, 4, 31, 0, 0 },  // V7:  45x45, data 124
            { 242, 22, 2, 38, 2, 39 }, // V8:  49x49, data 154
            { 292, 22, 3, 36, 2, 37 }, // V9:  53x53, data 182
            { 346, 26, 4, 43, 1, 44 }, // V10: 57x57, data 216
    };

    private static final int[][] ALIGN_POS = {
            null,
            {},
            { 6, 18 },
            { 6, 22 },
            { 6, 26 },
            { 6, 30 },
            { 6, 34 },
            { 6, 22, 38 },
            { 6, 24, 42 },
            { 6, 26, 46 },
            { 6, 28, 50 },
    };

    // Version info bits (for V7..V10, 18-bit BCH)
    private static final int[] VER_INFO = {
            0, 0, 0, 0, 0, 0, 0,
            0x07C94, // V7
            0x085BC, // V8
            0x09A99, // V9
            0x0A4D3, // V10
    };

    // Format info bits for ECC M (00) + mask 0..7 (already XOR'd with 0x5412)
    private static final int[] FMT_M = {
            0x5412, 0x5125, 0x5E7C, 0x5B4B, 0x45F9, 0x40CE, 0x4F97, 0x4AA0
    };

    static boolean[][] encode(String text) {
        byte[] bytes = text == null ? new byte[0] : text.getBytes(StandardCharsets.UTF_8);
        int version = pickVersion(bytes.length);
        int[] spec = VER_M[version];
        int dataCap = spec[2] * spec[3] + spec[4] * spec[5];

        // 1) Build data bit stream: mode(0100) + charCount(8 bits for V1-9, 16 bits for V10) + payload + terminator + pad
        int[] bits = new int[dataCap * 8];
        int bp = 0;
        bp = appendBits(bits, bp, 0b0100, 4);
        bp = appendBits(bits, bp, bytes.length, version >= 10 ? 16 : 8);
        for (byte b : bytes) {
            bp = appendBits(bits, bp, b & 0xFF, 8);
        }
        int term = Math.min(4, bits.length - bp);
        bp += term;
        while ((bp & 7) != 0) {
            bp++;
        }
        int[] dataCw = new int[dataCap];
        int cwIdx = 0;
        for (int i = 0; i < bp; i += 8) {
            int v = 0;
            for (int k = 0; k < 8; k++) {
                v = (v << 1) | bits[i + k];
            }
            dataCw[cwIdx++] = v;
        }
        int pad = 0;
        while (cwIdx < dataCap) {
            dataCw[cwIdx++] = (pad++ & 1) == 0 ? 0xEC : 0x11;
        }

        // 2) Reed-Solomon ECC per block & interleave
        int ecLen = spec[1];
        int g1Blocks = spec[2], g1Len = spec[3], g2Blocks = spec[4], g2Len = spec[5];
        int totalBlocks = g1Blocks + g2Blocks;
        int[][] dBlocks = new int[totalBlocks][];
        int[][] eBlocks = new int[totalBlocks][];
        int[] gen = rsGenerator(ecLen);
        int pos = 0;
        for (int b = 0; b < totalBlocks; b++) {
            int len = b < g1Blocks ? g1Len : g2Len;
            dBlocks[b] = Arrays.copyOfRange(dataCw, pos, pos + len);
            pos += len;
            eBlocks[b] = rsRemainder(dBlocks[b], gen);
        }
        int[] allCw = new int[spec[0]];
        int outPos = 0;
        int maxDataLen = Math.max(g1Len, g2Len);
        for (int i = 0; i < maxDataLen; i++) {
            for (int b = 0; b < totalBlocks; b++) {
                if (i < dBlocks[b].length) {
                    allCw[outPos++] = dBlocks[b][i];
                }
            }
        }
        for (int i = 0; i < ecLen; i++) {
            for (int b = 0; b < totalBlocks; b++) {
                allCw[outPos++] = eBlocks[b][i];
            }
        }

        // 3) Place function patterns + data modules
        int size = version * 4 + 17;
        boolean[][] isFunc = new boolean[size][size];
        boolean[][] base = new boolean[size][size];
        drawFunctionPatterns(version, size, base, isFunc);
        placeData(size, base, isFunc, allCw);

        // 4) Pick best mask (lowest penalty)
        int bestMask = 0;
        int bestPenalty = Integer.MAX_VALUE;
        boolean[][] bestGrid = null;
        for (int mask = 0; mask < 8; mask++) {
            boolean[][] cand = applyMask(size, base, isFunc, mask);
            drawFormatBits(size, cand, FMT_M[mask]);
            int pen = penalty(size, cand);
            if (pen < bestPenalty) {
                bestPenalty = pen;
                bestMask = mask;
                bestGrid = cand;
            }
        }
        return bestGrid;
    }

    private static int pickVersion(int byteLen) {
        for (int v = 1; v < VER_M.length; v++) {
            int cap = VER_M[v][2] * VER_M[v][3] + VER_M[v][4] * VER_M[v][5];
            int headerBits = 4 + (v >= 10 ? 16 : 8);
            if (headerBits + byteLen * 8 <= cap * 8) {
                return v;
            }
        }
        throw new IllegalArgumentException("QR payload too long: " + byteLen);
    }

    private static int appendBits(int[] bits, int pos, int val, int len) {
        for (int i = len - 1; i >= 0; i--) {
            bits[pos++] = (val >>> i) & 1;
        }
        return pos;
    }

    private static int gfMul(int x, int y) {
        int z = 0;
        for (int i = 7; i >= 0; i--) {
            z = (z << 1) ^ ((z >>> 7) * 0x11D);
            z ^= ((y >>> i) & 1) * x;
        }
        return z;
    }

    private static int[] rsGenerator(int degree) {
        int[] res = new int[degree];
        res[degree - 1] = 1;
        int root = 1;
        for (int i = 0; i < degree; i++) {
            for (int j = 0; j < degree; j++) {
                res[j] = gfMul(res[j], root);
                if (j + 1 < degree) {
                    res[j] ^= res[j + 1];
                }
            }
            root = gfMul(root, 0x02);
        }
        return res;
    }

    private static int[] rsRemainder(int[] data, int[] gen) {
        int[] rem = new int[gen.length];
        for (int b : data) {
            int factor = b ^ rem[0];
            System.arraycopy(rem, 1, rem, 0, rem.length - 1);
            rem[rem.length - 1] = 0;
            for (int i = 0; i < gen.length; i++) {
                rem[i] ^= gfMul(gen[i], factor);
            }
        }
        return rem;
    }

    private static void setFunc(boolean[][] grid, boolean[][] isFunc, int r, int c, boolean dark) {
        grid[r][c] = dark;
        isFunc[r][c] = true;
    }

    private static void drawFinder(boolean[][] grid, boolean[][] isFunc, int size, int cr, int cc) {
        for (int dr = -4; dr <= 4; dr++) {
            for (int dc = -4; dc <= 4; dc++) {
                int r = cr + dr, c = cc + dc;
                if (r >= 0 && r < size && c >= 0 && c < size) {
                    int dist = Math.max(Math.abs(dr), Math.abs(dc));
                    setFunc(grid, isFunc, r, c, dist != 2 && dist != 4);
                }
            }
        }
    }

    private static void drawAlignment(boolean[][] grid, boolean[][] isFunc, int cr, int cc) {
        for (int dr = -2; dr <= 2; dr++) {
            for (int dc = -2; dc <= 2; dc++) {
                int dist = Math.max(Math.abs(dr), Math.abs(dc));
                setFunc(grid, isFunc, cr + dr, cc + dc, dist != 1);
            }
        }
    }

    private static void drawFunctionPatterns(int version, int size, boolean[][] grid, boolean[][] isFunc) {
        for (int i = 0; i < size; i++) {
            setFunc(grid, isFunc, 6, i, (i & 1) == 0);
            setFunc(grid, isFunc, i, 6, (i & 1) == 0);
        }
        drawFinder(grid, isFunc, size, 3, 3);
        drawFinder(grid, isFunc, size, 3, size - 4);
        drawFinder(grid, isFunc, size, size - 4, 3);
        int[] ap = ALIGN_POS[version];
        for (int i = 0; i < ap.length; i++) {
            for (int j = 0; j < ap.length; j++) {
                if ((i == 0 && j == 0) || (i == 0 && j == ap.length - 1) || (i == ap.length - 1 && j == 0)) {
                    continue;
                }
                drawAlignment(grid, isFunc, ap[i], ap[j]);
            }
        }
        // Reserve format info modules
        for (int i = 0; i <= 5; i++) { setFunc(grid, isFunc, 8, i, false); setFunc(grid, isFunc, i, 8, false); }
        setFunc(grid, isFunc, 8, 7, false);
        setFunc(grid, isFunc, 8, 8, false);
        setFunc(grid, isFunc, 7, 8, false);
        for (int i = 0; i < 8; i++) { setFunc(grid, isFunc, 8, size - 1 - i, false); }
        for (int i = 0; i < 7; i++) { setFunc(grid, isFunc, size - 1 - i, 8, false); }
        // Dark module
        setFunc(grid, isFunc, size - 8, 8, true);
        // Version info (V7+)
        if (version >= 7) {
            int vi = VER_INFO[version];
            for (int i = 0; i < 18; i++) {
                boolean bit = ((vi >>> i) & 1) != 0;
                int a = size - 11 + (i % 3);
                int b = i / 3;
                setFunc(grid, isFunc, a, b, bit);
                setFunc(grid, isFunc, b, a, bit);
            }
        }
    }

    private static void drawFormatBits(int size, boolean[][] grid, int fmt) {
        for (int i = 0; i <= 5; i++) grid[8][i] = ((fmt >>> (14 - i)) & 1) != 0;
        grid[8][7] = ((fmt >>> 8) & 1) != 0;
        grid[8][8] = ((fmt >>> 7) & 1) != 0;
        grid[7][8] = ((fmt >>> 6) & 1) != 0;
        for (int i = 9; i < 15; i++) grid[14 - i][8] = ((fmt >>> (14 - i)) & 1) != 0;
        for (int i = 0; i < 8; i++) grid[8][size - 1 - i] = ((fmt >>> i) & 1) != 0;
        for (int i = 8; i < 15; i++) grid[size - 15 + i][8] = ((fmt >>> i) & 1) != 0;
        grid[size - 8][8] = true;
    }

    private static void placeData(int size, boolean[][] grid, boolean[][] isFunc, int[] allCw) {
        int bitIdx = 0;
        int totalBits = allCw.length * 8;
        boolean up = true;
        for (int right = size - 1; right >= 1; right -= 2) {
            if (right == 6) right = 5;
            for (int vert = 0; vert < size; vert++) {
                int r = up ? (size - 1 - vert) : vert;
                for (int j = 0; j < 2; j++) {
                    int c = right - j;
                    if (!isFunc[r][c]) {
                        boolean dark = false;
                        if (bitIdx < totalBits) {
                            dark = ((allCw[bitIdx >>> 3] >>> (7 - (bitIdx & 7))) & 1) != 0;
                            bitIdx++;
                        }
                        grid[r][c] = dark;
                    }
                }
            }
            up = !up;
        }
    }

    private static boolean[][] applyMask(int size, boolean[][] base, boolean[][] isFunc, int mask) {
        boolean[][] out = new boolean[size][size];
        for (int r = 0; r < size; r++) {
            for (int c = 0; c < size; c++) {
                boolean inv = !isFunc[r][c] && switch (mask) {
                    case 0 -> ((r + c) & 1) == 0;
                    case 1 -> (r & 1) == 0;
                    case 2 -> (c % 3) == 0;
                    case 3 -> ((r + c) % 3) == 0;
                    case 4 -> (((r / 2) + (c / 3)) & 1) == 0;
                    case 5 -> ((r * c) & 1) + ((r * c) % 3) == 0;
                    case 6 -> ((((r * c) & 1) + ((r * c) % 3)) & 1) == 0;
                    default -> ((((r + c) & 1) + ((r * c) % 3)) & 1) == 0;
                };
                out[r][c] = base[r][c] ^ inv;
            }
        }
        return out;
    }

    private static int penalty(int size, boolean[][] g) {
        int pen = 0;
        // Rule 1: runs of 5+
        for (int r = 0; r < size; r++) {
            int run = 1;
            for (int c = 1; c < size; c++) {
                if (g[r][c] == g[r][c - 1]) {
                    run++;
                    if (run == 5) pen += 3;
                    else if (run > 5) pen += 1;
                } else run = 1;
            }
        }
        for (int c = 0; c < size; c++) {
            int run = 1;
            for (int r = 1; r < size; r++) {
                if (g[r][c] == g[r - 1][c]) {
                    run++;
                    if (run == 5) pen += 3;
                    else if (run > 5) pen += 1;
                } else run = 1;
            }
        }
        // Rule 2: 2x2 blocks
        for (int r = 0; r < size - 1; r++) {
            for (int c = 0; c < size - 1; c++) {
                boolean v = g[r][c];
                if (v == g[r][c + 1] && v == g[r + 1][c] && v == g[r + 1][c + 1]) pen += 3;
            }
        }
        // Rule 4: dark ratio
        int dark = 0;
        for (int r = 0; r < size; r++) for (int c = 0; c < size; c++) if (g[r][c]) dark++;
        int pct = Math.abs(dark * 20 / (size * size) - 10);
        pen += pct * 10;
        return pen;
    }
}
