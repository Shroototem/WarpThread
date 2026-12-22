package shroototem.warpthread.layer1;

import java.nio.file.Path;

public record VfsArchiveRecord(
	int archiveId,
	String canonicalPathKey,
	Path archivePath,
	long fileSize,
	long lastModifiedMillis,
	int entryStartIndex,
	int entryEndIndex
) {
}
