package dev.junta.firmamobile.storagehygiene

import java.io.IOException
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.SecureDirectoryStream
import java.nio.file.attribute.BasicFileAttributeView
import java.nio.file.attribute.BasicFileAttributes

private const val MAX_ENTRIES = 4_096
private const val MAX_ROOT_COMPONENTS = 64

internal class CacheEntry(
    val relativePath: String,
    val attributes: BasicFileAttributes,
    private val rootKey: Any,
    private val locked: Boolean,
) {
    fun matches(other: CacheEntry): Boolean =
        relativePath == other.relativePath && rootKey == other.rootKey &&
            attributes.fileKey() == other.attributes.fileKey() && sameVersion(other.attributes)

    private fun sameVersion(other: BasicFileAttributes): Boolean =
        attributes.size() == other.size() && attributes.lastModifiedTime() == other.lastModifiedTime() &&
            attributes.lastAccessTime() == other.lastAccessTime() && attributes.creationTime() == other.creationTime()

    fun propose(ownership: CacheOwnership, now: Long, ttl: Long): ReclaimCandidate? {
        val use = if (locked) null else ownership.lookup(relativePath)
        if (use !is CacheUse.Idle) return null
        val modified = attributes.lastModifiedTime().toMillis()
        val accessed = attributes.lastAccessTime().toMillis()
        val latest = maxOf(modified, accessed, use.lastUsedMillis)
        return if (minOf(modified, accessed, use.lastUsedMillis) >= 0 && latest <= now) {
            val reason = if (now - latest >= ttl) ReclaimReason.EXPIRED else ReclaimReason.LRU
            ReclaimCandidate(this, latest, reason)
        } else {
            null
        }
    }
}

/** One bounded snapshot per audit. Non-secure providers are not silently downgraded to path-based recursion. */
internal class CacheTree(private val root: Path) {
    private var remaining = MAX_ENTRIES
    private val entries = mutableListOf<CacheEntry>()
    private val seen = mutableSetOf<Any>()
    private val aliases = mutableSetOf<Any>()

    fun read(): List<CacheEntry> {
        val rootKey = checkedRootKey()
        Files.newDirectoryStream(root).use { stream ->
            val directory = stream as? SecureDirectoryStream<Path> ?: throw IOException()
            checkDirectory(directory, rootKey)
            visit(directory, "", rootKey, false)
        }
        // Conservatively retain aliases even when one of the names is itself outside the allowlist.
        return entries.filterNot { it.attributes.fileKey() in aliases }
    }

    private fun checkedRootKey(): Any {
        ensureSafe(root.fileSystem == FileSystems.getDefault() && root.isAbsolute)
        ensureSafe(root.nameCount in 1..MAX_ROOT_COMPONENTS && root == root.normalize())
        ensureSafe(root.fileName.toString() == "cache")
        var current = root.root
        var key: Any? = null
        for (name in root) {
            current = current.resolve(name)
            val attributes = Files.readAttributes(current, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
            ensureSafe(attributes.isDirectory && !attributes.isSymbolicLink)
            key = attributes.fileKey()
        }
        return key ?: throw IOException()
    }

    private fun checkDirectory(directory: SecureDirectoryStream<Path>, expectedKey: Any?) {
        val view = directory.getFileAttributeView(BasicFileAttributeView::class.java)
        ensureSafe(expectedKey != null && view?.readAttributes()?.fileKey() == expectedKey)
    }

    private fun visit(directory: SecureDirectoryStream<Path>, prefix: String, rootKey: Any, locked: Boolean) {
        val children = mutableListOf<Path>()
        for (child in directory) {
            ensureSafe(remaining > 0 && !Thread.currentThread().isInterrupted)
            remaining--
            children.add(child.fileName)
        }
        val locks = DirectoryLocks(children.map { it.toString() })
        for (name in children) {
            val attrs = directory.getFileAttributeView(name, BasicFileAttributeView::class.java, NOFOLLOW_LINKS)
                ?.readAttributes() ?: throw IOException()
            val path = prefix + name
            val protected = locked || locks.protects(name.toString())
            when {
                attrs.isSymbolicLink -> continue
                attrs.isRegularFile -> record(path, attrs, rootKey, protected)
                attrs.isDirectory && scratchDirectory(path) ->
                    directory.newDirectoryStream(name, NOFOLLOW_LINKS).use {
                        checkDirectory(it, attrs.fileKey())
                        visit(it, "$path/", rootKey, protected)
                    }
            }
        }
    }

    private fun record(path: String, attrs: BasicFileAttributes, rootKey: Any, protected: Boolean) {
        val key = attrs.fileKey() ?: throw IOException()
        if (!seen.add(key)) aliases.add(key)
        if (temporaryFile(path)) {
            ensureSafe(attrs.size() >= 0)
            entries.add(CacheEntry(path, attrs, rootKey, protected))
        }
    }

    private fun ensureSafe(condition: Boolean) {
        if (!condition) throw IOException()
    }
}
