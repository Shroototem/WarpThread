package shroototem.warpthread.layer0;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;

/**
 * Pure Java 25 implementation of the standard LZ4 block compression format.
 * Zero external dependencies and zero native binaries.
 */
public final class Lz4BlockCodec {
	private static final int MIN_MATCH = 4;
	private static final int LAST_LITERALS = 5;
	private static final int MF_LIMIT = 12;
	private static final int HASH_LOG = 14;
	private static final int HASH_TABLE_SIZE = 1 << HASH_LOG;
	private static final int MAX_DISTANCE = 65535;
	private static final int ML_BITS = 4;
	private static final int ML_MASK = (1 << ML_BITS) - 1;
	private static final int RUN_BITS = 8 - ML_BITS;
	private static final int RUN_MASK = (1 << RUN_BITS) - 1;

	private Lz4BlockCodec() {
	}

	public static byte[] compress(byte[] src) {
		return compress(src, 0, src.length);
	}

	public static byte[] compress(byte[] src, int srcOff, int srcLen) {
		if (srcOff < 0 || srcLen < 0 || srcOff > src.length - srcLen) {
			throw new IndexOutOfBoundsException("Invalid source range");
		}
		if (srcLen == 0) {
			return new byte[0];
		}

		ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(16, srcLen / 2 + 16));
		int srcEnd = srcOff + srcLen;
		int matchLimit = srcEnd - LAST_LITERALS;
		int mflimit = srcEnd - MF_LIMIT;

		if (srcLen <= MF_LIMIT) {
			writeLiteralsOnly(out, src, srcOff, srcLen);
			return out.toByteArray();
		}

		int[] hashTable = new int[HASH_TABLE_SIZE];
		Arrays.fill(hashTable, -1);

		int ip = srcOff;
		int anchor = srcOff;
		hashTable[hashSequence(readIntLE(src, ip))] = ip;
		ip++;

		while (ip <= mflimit) {
			int ref;
			int seq;
			int step = 1;
			int searchMatchNb = 1 << 6;

			do {
				seq = readIntLE(src, ip);
				int h = hashSequence(seq);
				ref = hashTable[h];
				hashTable[h] = ip;
				if (ref >= srcOff && (ip - ref) <= MAX_DISTANCE && readIntLE(src, ref) == seq) {
					break;
				}
				ip += step;
				step = searchMatchNb++ >>> 6;
			} while (ip <= mflimit);

			if (ip > mflimit) {
				break;
			}

			// Catch up match start backwards within anchor bounds.
			while (ip > anchor && ref > srcOff && src[ip - 1] == src[ref - 1]) {
				ip--;
				ref--;
			}

			int literalLen = ip - anchor;
			int offset = ip - ref;

			// Compute match length.
			int matchStart = ip;
			ip += MIN_MATCH;
			ref += MIN_MATCH;
			while (ip < matchLimit && src[ip] == src[ref]) {
				ip++;
				ref++;
			}
			int matchLen = (ip - matchStart) - MIN_MATCH;

			int litToken = Math.min(literalLen, RUN_MASK);
			int matchToken = Math.min(matchLen, ML_MASK);
			out.write((litToken << ML_BITS) | matchToken);

			if (literalLen >= RUN_MASK) {
				writeLengthExtension(out, literalLen - RUN_MASK);
			}
			out.write(src, anchor, literalLen);

			// 2-byte little-endian match offset.
			out.write(offset & 0xFF);
			out.write((offset >>> 8) & 0xFF);

			if (matchLen >= ML_MASK) {
				writeLengthExtension(out, matchLen - ML_MASK);
			}

			anchor = ip;
			if (ip <= mflimit) {
				hashTable[hashSequence(readIntLE(src, ip - 2))] = ip - 2;
				hashTable[hashSequence(readIntLE(src, ip))] = ip;
				ip++;
			}
		}

		int lastLiterals = srcEnd - anchor;
		if (lastLiterals > 0) {
			writeLiteralsOnly(out, src, anchor, lastLiterals);
		}
		return out.toByteArray();
	}

	public static byte[] decompress(byte[] compressed, int uncompressedSize) throws IOException {
		return decompress(compressed, 0, compressed.length, uncompressedSize);
	}

	public static byte[] decompress(byte[] compressed, int compOff, int compLen, int uncompressedSize) throws IOException {
		if (uncompressedSize < 0) {
			throw new IOException("Negative uncompressedSize: " + uncompressedSize);
		}
		if (compOff < 0 || compLen < 0 || compOff > compressed.length - compLen) {
			throw new IOException("Compressed slice out of bounds");
		}
		if (uncompressedSize == 0) {
			if (compLen != 0) {
				throw new IOException("Expected empty compressed stream for 0-byte payload, got " + compLen + " bytes");
			}
			return new byte[0];
		}

		byte[] dst = new byte[uncompressedSize];
		int ip = compOff;
		int iend = compOff + compLen;
		int op = 0;

		while (ip < iend) {
			int token = compressed[ip++] & 0xFF;
			int literalLen = token >>> ML_BITS;
			if (literalLen == RUN_MASK) {
				int s;
				do {
					if (ip >= iend) {
						throw new IOException("Truncated LZ4 literal length");
					}
					s = compressed[ip++] & 0xFF;
					literalLen += s;
					if (literalLen < 0) {
						throw new IOException("LZ4 literal length overflow");
					}
				} while (s == 255);
			}

			if (literalLen > iend - ip || literalLen > uncompressedSize - op) {
				throw new IOException("LZ4 literal copy out of bounds (litLen=" + literalLen + ")");
			}
			System.arraycopy(compressed, ip, dst, op, literalLen);
			ip += literalLen;
			op += literalLen;

			if (ip >= iend) {
				break;
			}

			if (iend - ip < 2) {
				throw new IOException("Truncated LZ4 match offset");
			}
			int offset = (compressed[ip] & 0xFF) | ((compressed[ip + 1] & 0xFF) << 8);
			ip += 2;
			if (offset <= 0 || offset > op) {
				throw new IOException("Invalid LZ4 match offset: " + offset + " (op=" + op + ")");
			}

			int matchLen = (token & ML_MASK);
			if (matchLen == ML_MASK) {
				int s;
				do {
					if (ip >= iend) {
						throw new IOException("Truncated LZ4 match length");
					}
					s = compressed[ip++] & 0xFF;
					matchLen += s;
					if (matchLen < 0) {
						throw new IOException("LZ4 match length overflow");
					}
				} while (s == 255);
			}
			matchLen += MIN_MATCH;
			if (matchLen > uncompressedSize - op) {
				throw new IOException("LZ4 match copy out of bounds (matchLen=" + matchLen + ")");
			}

			int matchPos = op - offset;
			if (offset >= matchLen) {
				System.arraycopy(dst, matchPos, dst, op, matchLen);
				op += matchLen;
			} else {
				// Overlapping copy (RLE-style): MUST copy byte-by-byte.
				for (int i = 0; i < matchLen; i++) {
					dst[op++] = dst[matchPos++];
				}
			}
		}

		if (op != uncompressedSize) {
			throw new IOException("LZ4 decompressed size mismatch: expected " + uncompressedSize + ", got " + op);
		}
		return dst;
	}

	private static void writeLiteralsOnly(ByteArrayOutputStream out, byte[] src, int off, int len) {
		int litToken = Math.min(len, RUN_MASK);
		out.write(litToken << ML_BITS);
		if (len >= RUN_MASK) {
			writeLengthExtension(out, len - RUN_MASK);
		}
		out.write(src, off, len);
	}

	private static void writeLengthExtension(ByteArrayOutputStream out, int remaining) {
		int r = remaining;
		while (r >= 255) {
			out.write(255);
			r -= 255;
		}
		out.write(r);
	}

	private static int readIntLE(byte[] data, int off) {
		return (data[off] & 0xFF)
			| ((data[off + 1] & 0xFF) << 8)
			| ((data[off + 2] & 0xFF) << 16)
			| ((data[off + 3] & 0xFF) << 24);
	}

	private static int hashSequence(int seq) {
		return (seq * 0x9E3779B1) >>> (32 - HASH_LOG);
	}
}
