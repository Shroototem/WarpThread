package shroototem.warpthread.layer1;

public record VfsEntry(
	int archiveId,
	String path,
	long dataOffset,
	long compressedSize,
	long uncompressedSize,
	int compressionMethod,
	int hotBlobOffset,
	int hotBlobLength
) {
	public boolean isHotCached() {
		return this.hotBlobOffset >= 0 && this.hotBlobLength > 0;
	}

	public boolean isDirectReadable() {
		return this.compressionMethod == 0 || this.compressionMethod == 8;
	}
}
