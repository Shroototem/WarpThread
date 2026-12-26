package shroototem.warpthread.layer0;

import java.io.IOException;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.nio.ByteOrder;
import java.util.Arrays;

/**
 * Pure Java 17 implementation of the standard LZ4 block compression format.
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

	private static final VarHandle INT_LE = MethodHandles.byteArrayViewVarHandle(int[].class, ByteOrder.LITTLE_ENDIAN);
	private static final VarHandle LONG_LE = MethodHandles.byteArrayViewVarHandle(long[].class, ByteOrder.LITTLE_ENDIAN);

	private static final ThreadLocal<HashState> HASH_STATE = ThreadLocal.withInitial(HashState::new);

	private static final class HashState {
		final int[] table = new int[HASH_TABLE_SIZE];
		int base = 1;

		int prepare(int srcLen) {
			if (this.base > Integer.MAX_VALUE - srcLen - 16 || this.base <= 0) {
				Arrays.fill(this.table, 0);
				this.base = 1;
			}
			int current = this.base;
			this.base = current + srcLen + 1;
			return current;
		}
	}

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

		int maxOut = srcLen + (srcLen >>> 8) + 16;
		byte[] out = new byte[maxOut];
		int srcEnd = srcOff + srcLen;
		int matchLimit = srcEnd - LAST_LITERALS;
		int mflimit = srcEnd - MF_LIMIT;

		if (srcLen <= MF_LIMIT) {
			int op = writeLiteralsOnly(out, 0, src, srcOff, srcLen);
			return Arrays.copyOf(out, op);
		}

		HashState state = HASH_STATE.get();
		int[] hashTable = state.table;
		int base = state.prepare(srcLen);
		int baseOff = base - srcOff;

		int ip = srcOff;
		int anchor = srcOff;
		int op = 0;
		hashTable[hashSequence(readIntLE(src, ip))] = ip + baseOff;
		ip++;

		while (ip <= mflimit) {
			int ref = 0;
			int seq;
			int step = 1;
			int searchMatchNb = 1 << 6;

			do {
				seq = readIntLE(src, ip);
				int h = hashSequence(seq);
				int entry = hashTable[h];
				hashTable[h] = ip + baseOff;
				if (entry >= base) {
					ref = entry - baseOff;
					if ((ip - ref) <= MAX_DISTANCE && readIntLE(src, ref) == seq) {
						break;
					}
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

			// Compute match length using 8-byte comparisons where safe.
			int matchStart = ip;
			ip += MIN_MATCH;
			ref += MIN_MATCH;
			int longLimit = matchLimit - 7;
			while (ip < longLimit) {
				long diff = (long) LONG_LE.get(src, ip) ^ (long) LONG_LE.get(src, ref);
				if (diff != 0L) {
					ip += Long.numberOfTrailingZeros(diff) >>> 3;
					break;
				}
				ip += 8;
				ref += 8;
			}
			if (ip >= longLimit) {
				while (ip < matchLimit && src[ip] == src[ref]) {
					ip++;
					ref++;
				}
			}
			int matchLen = (ip - matchStart) - MIN_MATCH;

			int litToken = Math.min(literalLen, RUN_MASK);
			int matchToken = Math.min(matchLen, ML_MASK);
			out[op++] = (byte) ((litToken << ML_BITS) | matchToken);

			if (literalLen >= RUN_MASK) {
				op = writeLengthExtension(out, op, literalLen - RUN_MASK);
			}
			if (literalLen <= 16) {
				for (int i = 0; i < literalLen; i++) {
					out[op++] = src[anchor + i];
				}
			} else {
				System.arraycopy(src, anchor, out, op, literalLen);
				op += literalLen;
			}

			// 2-byte little-endian match offset.
			out[op++] = (byte) offset;
			out[op++] = (byte) (offset >>> 8);

			if (matchLen >= ML_MASK) {
				op = writeLengthExtension(out, op, matchLen - ML_MASK);
			}

			anchor = ip;
			if (ip <= mflimit) {
				hashTable[hashSequence(readIntLE(src, ip - 2))] = (ip - 2) + baseOff;
				hashTable[hashSequence(readIntLE(src, ip))] = ip + baseOff;
				ip++;
			}
		}

		int lastLiterals = srcEnd - anchor;
		if (lastLiterals > 0) {
			op = writeLiteralsOnly(out, op, src, anchor, lastLiterals);
		}
		return Arrays.copyOf(out, op);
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
			if (literalLen <= 16) {
				if (literalLen <= 8 && ip + 8 <= iend && op + 8 <= uncompressedSize) {
					LONG_LE.set(dst, op, (long) LONG_LE.get(compressed, ip));
					ip += literalLen;
					op += literalLen;
				} else if (ip + 16 <= iend && op + 16 <= uncompressedSize) {
					LONG_LE.set(dst, op, (long) LONG_LE.get(compressed, ip));
					LONG_LE.set(dst, op + 8, (long) LONG_LE.get(compressed, ip + 8));
					ip += literalLen;
					op += literalLen;
				} else {
					for (int i = 0; i < literalLen; i++) {
						dst[op++] = compressed[ip++];
					}
				}
			} else {
				System.arraycopy(compressed, ip, dst, op, literalLen);
				ip += literalLen;
				op += literalLen;
			}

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
				if (matchLen <= 16) {
					if (matchLen <= 8 && op + 8 <= uncompressedSize) {
						LONG_LE.set(dst, op, (long) LONG_LE.get(dst, matchPos));
						op += matchLen;
					} else if (op + 16 <= uncompressedSize) {
						LONG_LE.set(dst, op, (long) LONG_LE.get(dst, matchPos));
						LONG_LE.set(dst, op + 8, (long) LONG_LE.get(dst, matchPos + 8));
						op += matchLen;
					} else {
						for (int i = 0; i < matchLen; i++) {
							dst[op++] = dst[matchPos++];
						}
					}
				} else {
					System.arraycopy(dst, matchPos, dst, op, matchLen);
					op += matchLen;
				}
			} else if (offset == 1) {
				byte fill = dst[matchPos];
				if (matchLen <= 16 && op + 16 <= uncompressedSize) {
					long pat = (fill & 0xFFL) * 0x0101010101010101L;
					LONG_LE.set(dst, op, pat);
					if (matchLen > 8) {
						LONG_LE.set(dst, op + 8, pat);
					}
					op += matchLen;
				} else {
					Arrays.fill(dst, op, op + matchLen, fill);
					op += matchLen;
				}
			} else if (offset == 4 && matchLen >= 8 && op + 8 <= uncompressedSize) {
				int pat32 = (int) INT_LE.get(dst, matchPos);
				long pat64 = (pat32 & 0xFFFFFFFFL) | ((long) pat32 << 32);
				int end = op + matchLen;
				int limit = end - 7;
				while (op < limit) {
					LONG_LE.set(dst, op, pat64);
					op += 8;
				}
				while (op < end) {
					dst[op++] = dst[matchPos++];
				}
			} else if (offset >= 8 && matchLen <= 32 && op + 32 <= uncompressedSize) {
				int end = op + matchLen;
				while (op < end) {
					LONG_LE.set(dst, op, (long) LONG_LE.get(dst, matchPos));
					op += 8;
					matchPos += 8;
				}
				op = end;
			} else if (matchLen <= 16) {
				for (int i = 0; i < matchLen; i++) {
					dst[op++] = dst[matchPos++];
				}
			} else {
				int end = op + matchLen;
				int copied = offset;
				System.arraycopy(dst, matchPos, dst, op, copied);
				op += copied;
				while (op < end) {
					int chunk = Math.min(copied, end - op);
					System.arraycopy(dst, matchPos, dst, op, chunk);
					op += chunk;
					copied += chunk;
				}
			}
		}

		if (op != uncompressedSize) {
			throw new IOException("LZ4 decompressed size mismatch: expected " + uncompressedSize + ", got " + op);
		}
		return dst;
	}

	private static int writeLiteralsOnly(byte[] out, int op, byte[] src, int off, int len) {
		int litToken = Math.min(len, RUN_MASK);
		out[op++] = (byte) (litToken << ML_BITS);
		if (len >= RUN_MASK) {
			op = writeLengthExtension(out, op, len - RUN_MASK);
		}
		System.arraycopy(src, off, out, op, len);
		return op + len;
	}

	private static int writeLengthExtension(byte[] out, int op, int remaining) {
		int r = remaining;
		while (r >= 255) {
			out[op++] = (byte) 255;
			r -= 255;
		}
		out[op++] = (byte) r;
		return op;
	}

	private static int readIntLE(byte[] data, int off) {
		return (int) INT_LE.get(data, off);
	}

	private static int hashSequence(int seq) {
		return (seq * 0x9E3779B1) >>> (32 - HASH_LOG);
	}
}
