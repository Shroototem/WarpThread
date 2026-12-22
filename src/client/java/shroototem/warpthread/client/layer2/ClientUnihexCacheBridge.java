package shroototem.warpthread.client.layer2;

import com.mojang.blaze3d.font.GlyphProvider;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.font.CodepointMap;
import net.minecraft.client.gui.font.providers.UnihexProvider;
import net.minecraft.resources.Identifier;
import shroototem.warpthread.layer2.UnihexCacheCodec;

public final class ClientUnihexCacheBridge {
	private static final Handles HANDLES = resolveHandles();

	private ClientUnihexCacheBridge() {
	}

	private record Handles(
		Constructor<?> providerCtor,
		Field glyphsField,
		Class<?> glyphClass,
		Constructor<?> glyphCtor,
		Field glyphContentsField,
		Field glyphLeftField,
		Field glyphRightField,
		Class<?> byteContentsClass,
		Constructor<?> byteContentsCtor,
		Field byteContentsArrField,
		Class<?> shortContentsClass,
		Constructor<?> shortContentsCtor,
		Field shortContentsArrField,
		Class<?> intContentsClass,
		Constructor<?> intContentsCtor,
		Field intContentsArrField,
		Field intContentsBitWidthField,
		Field overrideFromField,
		Field overrideToField,
		Field overrideDimsField
	) {
	}

	private static Handles resolveHandles() {
		try {
			Class<?> providerClass = UnihexProvider.class;
			Constructor<?> providerCtor = providerClass.getDeclaredConstructor(CodepointMap.class);
			providerCtor.setAccessible(true);
			Field glyphsField = providerClass.getDeclaredField("glyphs");
			glyphsField.setAccessible(true);

			String base = "net.minecraft.client.gui.font.providers.UnihexProvider$";
			Class<?> lineDataClass = Class.forName(base + "LineData");
			Class<?> glyphClass = Class.forName(base + "Glyph");
			Constructor<?> glyphCtor = glyphClass.getDeclaredConstructor(lineDataClass, int.class, int.class);
			glyphCtor.setAccessible(true);
			Field glyphContentsField = glyphClass.getDeclaredField("contents");
			glyphContentsField.setAccessible(true);
			Field glyphLeftField = glyphClass.getDeclaredField("left");
			glyphLeftField.setAccessible(true);
			Field glyphRightField = glyphClass.getDeclaredField("right");
			glyphRightField.setAccessible(true);

			Class<?> byteClass = Class.forName(base + "ByteContents");
			Constructor<?> byteCtor = byteClass.getDeclaredConstructor(byte[].class);
			byteCtor.setAccessible(true);
			Field byteArr = byteClass.getDeclaredField("contents");
			byteArr.setAccessible(true);

			Class<?> shortClass = Class.forName(base + "ShortContents");
			Constructor<?> shortCtor = shortClass.getDeclaredConstructor(short[].class);
			shortCtor.setAccessible(true);
			Field shortArr = shortClass.getDeclaredField("contents");
			shortArr.setAccessible(true);

			Class<?> intClass = Class.forName(base + "IntContents");
			Constructor<?> intCtor = intClass.getDeclaredConstructor(int[].class, int.class);
			intCtor.setAccessible(true);
			Field intArr = intClass.getDeclaredField("contents");
			intArr.setAccessible(true);
			Field intBitWidth = intClass.getDeclaredField("bitWidth");
			intBitWidth.setAccessible(true);

			Class<?> overrideClass = Class.forName(base + "OverrideRange");
			Field overrideFrom = overrideClass.getDeclaredField("from");
			overrideFrom.setAccessible(true);
			Field overrideTo = overrideClass.getDeclaredField("to");
			overrideTo.setAccessible(true);
			Field overrideDims = overrideClass.getDeclaredField("dimensions");
			overrideDims.setAccessible(true);

			return new Handles(
				providerCtor,
				glyphsField,
				glyphClass,
				glyphCtor,
				glyphContentsField,
				glyphLeftField,
				glyphRightField,
				byteClass,
				byteCtor,
				byteArr,
				shortClass,
				shortCtor,
				shortArr,
				intClass,
				intCtor,
				intArr,
				intBitWidth,
				overrideFrom,
				overrideTo,
				overrideDims
			);
		} catch (Throwable _) {
			return null;
		}
	}

	public static long computeConfigHash(Identifier hexFile, List<?> sizeOverrides, long packListHash) {
		try {
			MessageDigest md = MessageDigest.getInstance("SHA-256");
			md.update(hexFile.toString().getBytes(StandardCharsets.UTF_8));
			md.update((byte) 0);
			ByteBuffer buf = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN);
			buf.putLong(packListHash);
			buf.putInt(sizeOverrides == null ? 0 : sizeOverrides.size());
			md.update(buf.array(), 0, 12);
			if (sizeOverrides != null && HANDLES != null) {
				for (Object override : sizeOverrides) {
					int from = HANDLES.overrideFromField().getInt(override);
					int to = HANDLES.overrideToField().getInt(override);
					UnihexProvider.Dimensions dims = (UnihexProvider.Dimensions) HANDLES.overrideDimsField().get(override);
					buf.clear();
					buf.putInt(from);
					buf.putInt(to);
					buf.putInt(dims.left());
					buf.putInt(dims.right());
					md.update(buf.array(), 0, 16);
				}
			}
			return ByteBuffer.wrap(md.digest()).getLong();
		} catch (NoSuchAlgorithmException | ReflectiveOperationException e) {
			return packListHash ^ hexFile.hashCode();
		}
	}

	public static GlyphProvider reconstruct(UnihexCacheCodec.CachedUnihexTable table) {
		Handles h = HANDLES;
		if (h == null || table == null) {
			return null;
		}
		try {
			CodepointMap<Object> map = createGlyphMap(h.glyphClass());
			for (UnihexCacheCodec.CachedUnihexGlyph g : table.glyphs()) {
				Object lineData = switch (g.kind()) {
					case UnihexCacheCodec.KIND_BYTE_8 -> h.byteContentsCtor().newInstance((Object) g.rawBytes());
					case UnihexCacheCodec.KIND_SHORT_16 -> {
						short[] shorts = new short[16];
						ByteBuffer.wrap(g.rawBytes()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(shorts);
						yield h.shortContentsCtor().newInstance((Object) shorts);
					}
					case UnihexCacheCodec.KIND_INT_24, UnihexCacheCodec.KIND_INT_32 -> {
						int[] ints = new int[16];
						ByteBuffer.wrap(g.rawBytes()).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(ints);
						int bitWidth = g.kind() == UnihexCacheCodec.KIND_INT_24 ? 24 : 32;
						yield h.intContentsCtor().newInstance(ints, bitWidth);
					}
					default -> null;
				};
				if (lineData == null) {
					return null;
				}
				Object glyph = h.glyphCtor().newInstance(lineData, g.left() & 0xFF, g.right() & 0xFF);
				map.put(g.codepoint(), glyph);
			}
			return (GlyphProvider) h.providerCtor().newInstance(map);
		} catch (Throwable _) {
			return null;
		}
	}

	@SuppressWarnings("unchecked")
	public static UnihexCacheCodec.CachedUnihexTable snapshot(String key, long configHash, UnihexProvider provider) {
		Handles h = HANDLES;
		if (h == null || provider == null) {
			return null;
		}
		try {
			CodepointMap<Object> map = (CodepointMap<Object>) h.glyphsField().get(provider);
			if (map == null) {
				return null;
			}
			List<UnihexCacheCodec.CachedUnihexGlyph> out = new ArrayList<>(65_536);
			boolean[] failed = {false};
			map.forEach((cp, glyph) -> {
				if (failed[0] || glyph == null) {
					return;
				}
				try {
					Object contents = h.glyphContentsField().get(glyph);
					int left = h.glyphLeftField().getInt(glyph);
					int right = h.glyphRightField().getInt(glyph);
					if (left < 0 || left > 127 || right < 0 || right > 127) {
						failed[0] = true;
						return;
					}
					Class<?> cls = contents.getClass();
					if (cls == h.byteContentsClass()) {
						byte[] bytes = ((byte[]) h.byteContentsArrField().get(contents)).clone();
						out.add(new UnihexCacheCodec.CachedUnihexGlyph(
							cp, UnihexCacheCodec.KIND_BYTE_8, (byte) left, (byte) right, bytes
						));
					} else if (cls == h.shortContentsClass()) {
						short[] shorts = (short[]) h.shortContentsArrField().get(contents);
						byte[] raw = new byte[32];
						ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(shorts);
						out.add(new UnihexCacheCodec.CachedUnihexGlyph(
							cp, UnihexCacheCodec.KIND_SHORT_16, (byte) left, (byte) right, raw
						));
					} else if (cls == h.intContentsClass()) {
						int[] ints = (int[]) h.intContentsArrField().get(contents);
						int bitWidth = h.intContentsBitWidthField().getInt(contents);
						byte kind = bitWidth == 24 ? UnihexCacheCodec.KIND_INT_24 : UnihexCacheCodec.KIND_INT_32;
						byte[] raw = new byte[64];
						ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().put(ints);
						out.add(new UnihexCacheCodec.CachedUnihexGlyph(
							cp, kind, (byte) left, (byte) right, raw
						));
					} else {
						failed[0] = true;
					}
				} catch (Throwable _) {
					failed[0] = true;
				}
			});
			if (failed[0]) {
				return null;
			}
			return new UnihexCacheCodec.CachedUnihexTable(key, configHash, out);
		} catch (Throwable _) {
			return null;
		}
	}

	private static CodepointMap<Object> createGlyphMap(Class<?> glyphClass) {
		return new CodepointMap<>(
			len -> (Object[]) java.lang.reflect.Array.newInstance(glyphClass, len),
			len -> (Object[][]) java.lang.reflect.Array.newInstance(glyphClass, len, 0)
		);
	}
}
