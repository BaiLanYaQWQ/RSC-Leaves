package org.leavesmc.leaves.config;

import com.sun.jna.Native;
import com.sun.jna.platform.linux.XAttr;
import com.sun.jna.platform.linux.XAttrUtil;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.CharBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AccessDeniedException;
import java.nio.file.FileSystemException;
import java.nio.file.FileSystemLoopException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFileAttributeView;
import java.util.Objects;

/** Stage complete UTF-8 configuration files beside their real destination, including symlink targets. */
public final class AtomicConfigFile {
    private static volatile boolean linuxAcl = "Linux".equals(System.getProperty("os.name"));

    private AtomicConfigFile() {}

    /** Bukkit's File overload replaces malformed UTF-8 before YAML parsing, which can corrupt a later save. */
    public static void load(Path file, YamlConfiguration config) throws IOException, InvalidConfigurationException {
        Path path = file.toRealPath();
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
            throw new FileSystemException(file.toString(), null, "Expected a regular file");
        }
        try (var stream = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS);
             var reader = new InputStreamReader(stream, StandardCharsets.UTF_8.newDecoder())) {
            config.load(reader);
        } catch (CharacterCodingException failure) {
            throw new IOException("Invalid UTF-8. Restore a backup or save the original file as UTF-8 before retrying.", failure);
        }
    }

    public static void write(Path file, String text) throws IOException {
        Path absolute = file.toAbsolutePath();
        if (absolute.getParent() == null) throw new FileSystemException(file.toString(), null, "Expected a file");
        Files.createDirectories(absolute.getParent());
        Target target = resolve(absolute);
        Path temporary = Files.createTempFile(target.path.getParent(), ".leaves-config-", ".tmp");
        try {
            // Close the complete file before publishing it. A synchronous fsync can block the server tick.
            try (var output = FileChannel.open(temporary, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
                var bytes = StandardCharsets.UTF_8.newEncoder().encode(CharBuffer.wrap(text));
                while (bytes.hasRemaining()) output.write(bytes);
                if (target.exists) copyAccess(target, temporary);
            }
            if (!target.equals(resolve(absolute))) {
                throw new FileSystemException(file.toString(), null, "Configuration changed during save");
            }
            // Never fall back to truncating an existing file if the filesystem lacks atomic replacement.
            Files.move(temporary, target.path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException | RuntimeException | Error failure) {
            try {
                Files.deleteIfExists(temporary);
            } catch (IOException | SecurityException cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    private record Target(Path path, boolean exists, Object key, long size, FileTime modified) {}

    private static Target resolve(Path file) throws IOException {
        Path path = file;
        for (int links = 0; links < 40; links++) {
            if (path.getParent() == null) throw new FileSystemException(path.toString(), null, "Expected a file");
            path = path.getParent().toRealPath().resolve(path.getFileName());
            BasicFileAttributes attributes;
            try {
                attributes = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            } catch (NoSuchFileException missing) {
                return new Target(path, false, null, 0, null);
            }
            if (attributes.isSymbolicLink()) {
                // Relative links are interpreted from their parent, including a missing final file.
                path = path.resolveSibling(Files.readSymbolicLink(path));
                continue;
            }
            if (!attributes.isRegularFile()) throw new FileSystemException(path.toString(), null, "Expected a regular file");
            // Renaming needs only directory permissions. Respect the original file's write access too.
            if (!Files.isWritable(path)) throw new AccessDeniedException(path.toString());
            return new Target(path, true, attributes.fileKey(), attributes.size(), attributes.lastModifiedTime());
        }
        throw new FileSystemLoopException(file.toString());
    }

    private static void copyAccess(Target target, Path replacement) throws IOException {
        Path original = target.path;
        var posix = Files.getFileAttributeView(original, PosixFileAttributeView.class, LinkOption.NOFOLLOW_LINKS);
        if (posix != null) {
            var source = posix.readAttributes();
            if (!source.isRegularFile() || !Objects.equals(source.fileKey(), target.key)) {
                throw new FileSystemException(original.toString(), null, "Configuration changed during save");
            }
            var view = Files.getFileAttributeView(replacement, PosixFileAttributeView.class, LinkOption.NOFOLLOW_LINKS);
            var current = view.readAttributes();
            if (!source.group().equals(current.group())) view.setGroup(source.group());
            if (!source.owner().equals(current.owner())) view.setOwner(source.owner());
            // POSIX group bits represent the ACL mask. Restore the actual ACL before widening the
            // temporary file's 0600 mode, including when its directory supplied a default ACL.
            if (linuxAcl && original.getFileSystem() == FileSystems.getDefault()) {
                try {
                    LinuxAcl.copy(original.toString(), replacement.toString());
                } catch (LinkageError | SecurityException unavailable) {
                    linuxAcl = false;
                    System.getLogger(AtomicConfigFile.class.getName()).log(System.Logger.Level.WARNING,
                        "Linux ACL support unavailable. Preserving only file owner, group and mode. " + unavailable);
                }
            }
            view.setPermissions(source.permissions());
        } else {
            var acl = Files.getFileAttributeView(original, AclFileAttributeView.class, LinkOption.NOFOLLOW_LINKS);
            if (acl != null) {
                var view = Files.getFileAttributeView(replacement, AclFileAttributeView.class, LinkOption.NOFOLLOW_LINKS);
                if (!acl.getOwner().equals(view.getOwner())) view.setOwner(acl.getOwner());
                view.setAcl(acl.getAcl());
            }
        }
    }

    /** Load Minecraft's bundled JNA only on Linux. The l* operations never follow the final link. */
    private static final class LinuxAcl {
        private static final String NAME = "system.posix_acl_access";

        private static void copy(String source, String target) throws IOException {
            if (present(source)) {
                XAttrUtil.lSetXAttr(target, NAME, XAttrUtil.lGetXAttrBytes(source, NAME));
            } else if (present(target)) {
                XAttrUtil.lRemoveXAttr(target, NAME);
            }
        }

        private static boolean present(String file) throws IOException {
            if (XAttr.INSTANCE.lgetxattr(file, NAME, (byte[]) null, XAttr.size_t.ZERO).longValue() >= 0) return true;
            int error = Native.getLastError();
            if (error == XAttr.ENODATA || error == XAttr.ENOTSUP) return false;
            throw new FileSystemException(file, null, "Cannot read Linux ACL (errno " + error + ")");
        }
    }
}
