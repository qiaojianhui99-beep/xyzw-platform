package com.xyzw.helper.gameprotocol;

/**
 * 旧版 lz4js (node_modules/lz4js/lz4.js) 的 LZ4 Frame 压缩器逐算法移植。
 * 用于保证 lx 通道的压缩字节与旧 JS 实现完全一致（标准常量与块压缩循环均对齐）。
 */
final class Lz4JsFrameCompressor {

    private static final int MAGIC = 0x184D2204;
    private static final byte FD_VERSION = 0x40;
    private static final byte BD_DEFAULT = (byte) 0x70;
    private static final int MAX_BLOCK_SIZE = 0x400000;

    private static final int MIN_MATCH = 4;
    private static final int MIN_LENGTH = 13;
    private static final int SEARCH_LIMIT = 5;
    private static final int SKIP_TRIGGER = 6;
    private static final int HASH_SIZE = 1 << 16;
    private static final int ML_BITS = 4;
    private static final int ML_MASK = (1 << ML_BITS) - 1;
    private static final int RUN_BITS = 4;
    private static final int RUN_MASK = (1 << RUN_BITS) - 1;

    private Lz4JsFrameCompressor() {
    }

    static byte[] compress(byte[] src) {
        int capacity = compressBound(src.length);
        byte[] dst = new byte[capacity];
        int dIndex = 0;

        writeU32(dst, dIndex, MAGIC);
        dIndex += 4;

        dst[dIndex++] = FD_VERSION;
        dst[dIndex++] = BD_DEFAULT;

        dst[dIndex] = (byte) (xxh32(0, dst, 4, dIndex - 4) >>> 8);
        dIndex++;

        int[] hashTable = new int[HASH_SIZE];
        byte[] blockBuf = new byte[MAX_BLOCK_SIZE + (MAX_BLOCK_SIZE / 255) + 16];

        int remaining = src.length;
        int sIndex = 0;
        while (remaining > 0) {
            int blockSize = Math.min(remaining, MAX_BLOCK_SIZE);
            int compSize = compressBlock(src, blockBuf, sIndex, blockSize, hashTable);
            if (compSize > blockSize || compSize == 0) {
                writeU32(dst, dIndex, 0x80000000 | blockSize);
                dIndex += 4;
                System.arraycopy(src, sIndex, dst, dIndex, blockSize);
                dIndex += blockSize;
            } else {
                writeU32(dst, dIndex, compSize);
                dIndex += 4;
                System.arraycopy(blockBuf, 0, dst, dIndex, compSize);
                dIndex += compSize;
            }
            sIndex += blockSize;
            remaining -= blockSize;
        }
        writeU32(dst, dIndex, 0);
        dIndex += 4;

        byte[] out = new byte[dIndex];
        System.arraycopy(dst, 0, out, 0, dIndex);
        return out;
    }

    private static int compressBlock(byte[] src, byte[] dst, int sIndex, int sLength, int[] hashTable) {
        int dIndex = 0;
        int sEnd = sLength + sIndex;
        int mAnchor = sIndex;

        if (sLength >= MIN_LENGTH) {
            int searchMatchCount = (1 << SKIP_TRIGGER) + 3;
            while (sIndex + MIN_MATCH < sEnd - SEARCH_LIMIT) {
                int seq = readU32(src, sIndex);
                int hash = hashU32(seq);
                hash = ((hash >>> 16) ^ hash) & 0xffff;

                int mIndex = hashTable[hash] - 1;
                hashTable[hash] = sIndex + 1;

                if (mIndex < 0 || ((sIndex - mIndex) >>> 16) > 0 || readU32(src, mIndex) != seq) {
                    int mStep = searchMatchCount++ >> SKIP_TRIGGER;
                    sIndex += mStep;
                    continue;
                }

                searchMatchCount = (1 << SKIP_TRIGGER) + 3;

                int literalCount = sIndex - mAnchor;
                int mOffset = sIndex - mIndex;

                sIndex += MIN_MATCH;
                mIndex += MIN_MATCH;

                int matchStart = sIndex;
                while (sIndex < sEnd - SEARCH_LIMIT && src[sIndex] == src[mIndex]) {
                    sIndex++;
                    mIndex++;
                }
                int mLength = sIndex - matchStart;

                int token = Math.min(mLength, ML_MASK);
                if (literalCount >= RUN_MASK) {
                    dst[dIndex++] = (byte) ((RUN_MASK << ML_BITS) + token);
                    int n = literalCount - RUN_MASK;
                    for (; n >= 0xff; n -= 0xff) {
                        dst[dIndex++] = (byte) 0xff;
                    }
                    dst[dIndex++] = (byte) n;
                } else {
                    dst[dIndex++] = (byte) ((literalCount << ML_BITS) + token);
                }

                for (int i = 0; i < literalCount; i++) {
                    dst[dIndex++] = src[mAnchor + i];
                }

                dst[dIndex++] = (byte) mOffset;
                dst[dIndex++] = (byte) (mOffset >> 8);

                if (mLength >= ML_MASK) {
                    int n = mLength - ML_MASK;
                    for (; n >= 0xff; n -= 0xff) {
                        dst[dIndex++] = (byte) 0xff;
                    }
                    dst[dIndex++] = (byte) n;
                }

                mAnchor = sIndex;
            }
        }

        if (mAnchor == 0) {
            return 0;
        }

        int literalCount = sEnd - mAnchor;
        if (literalCount >= RUN_MASK) {
            dst[dIndex++] = (byte) (RUN_MASK << ML_BITS);
            int n = literalCount - RUN_MASK;
            for (; n >= 0xff; n -= 0xff) {
                dst[dIndex++] = (byte) 0xff;
            }
            dst[dIndex++] = (byte) n;
        } else {
            dst[dIndex++] = (byte) (literalCount << ML_BITS);
        }

        int cursor = mAnchor;
        while (cursor < sEnd) {
            dst[dIndex++] = src[cursor++];
        }
        return dIndex;
    }

    private static int compressBound(int n) {
        return n + (n / 255) + 16;
    }

    private static int hashU32(int a) {
        a = a + 2127912214 + (a << 12);
        a = a ^ -949894596 ^ (a >>> 19);
        a = (a + 374761393 + (a << 5));
        a = (a + -744332180) ^ (a << 9);
        a = (a + -42973499 + (a << 3));
        return (a ^ -1252372727 ^ (a >>> 16));
    }

    private static int readU32(byte[] b, int n) {
        return (b[n] & 0xff)
                | ((b[n + 1] & 0xff) << 8)
                | ((b[n + 2] & 0xff) << 16)
                | ((b[n + 3] & 0xff) << 24);
    }

    private static void writeU32(byte[] b, int n, int x) {
        b[n] = (byte) (x & 0xff);
        b[n + 1] = (byte) ((x >>> 8) & 0xff);
        b[n + 2] = (byte) ((x >>> 16) & 0xff);
        b[n + 3] = (byte) ((x >>> 24) & 0xff);
    }

    // ---- xxhash32 (lz4js/xxh32.js 移植，仅用于帧头描述符校验字节) ----

    private static final int PRIME1 = 0x9e3779b1;
    private static final int PRIME2 = 0x85ebca77;
    private static final int PRIME3 = 0xc2b2ae3d;
    private static final int PRIME4 = 0x27d4eb2f;
    private static final int PRIME5 = 0x165667b1;

    private static int rotl32(int x, int r) {
        return Integer.rotateLeft(x, r);
    }

    private static int rotmul32(int h, int r, int m) {
        return rotl32(h, r) * m;
    }

    private static int shiftxor32(int h, int s) {
        return h ^ (h >>> s);
    }

    private static int xxhapply(int h, int src, int m0, int s, int m1) {
        return rotmul32(src * m0 + h, s, m1);
    }

    private static int xxh1(int h, byte[] src, int index) {
        return rotmul32(h + (src[index] & 0xff) * PRIME5, 11, PRIME1);
    }

    private static int xxh4(int h, byte[] src, int index) {
        return xxhapply(h, readU32(src, index), PRIME3, 17, PRIME4);
    }

    private static int xxh32(int seed, byte[] src, int index, int len) {
        int h;
        int l = len;
        if (len >= 16) {
            int[] h4 = {
                    seed + PRIME1 + PRIME2,
                    seed + PRIME2,
                    seed,
                    seed - PRIME1
            };
            while (len >= 16) {
                h4[0] = xxhapply(h4[0], readU32(src, index), PRIME2, 13, PRIME1);
                h4[1] = xxhapply(h4[1], readU32(src, index + 4), PRIME2, 13, PRIME1);
                h4[2] = xxhapply(h4[2], readU32(src, index + 8), PRIME2, 13, PRIME1);
                h4[3] = xxhapply(h4[3], readU32(src, index + 12), PRIME2, 13, PRIME1);
                index += 16;
                len -= 16;
            }
            h = rotl32(h4[0], 1) + rotl32(h4[1], 7) + rotl32(h4[2], 12) + rotl32(h4[3], 18) + l;
        } else {
            h = seed + PRIME5 + len;
        }

        while (len >= 4) {
            h = xxh4(h, src, index);
            index += 4;
            len -= 4;
        }
        while (len > 0) {
            h = xxh1(h, src, index);
            index++;
            len--;
        }

        h = shiftxor32(shiftxor32(h, 15) * PRIME2, 13) * PRIME3;
        h = shiftxor32(h, 16);
        return h;
    }
}
