package edu.ustc.classroom.service;

import java.awt.image.BufferedImage;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

@Service
public class MediaStore {
    private static final long MAX_BYTES = 100L * 1024 * 1024;
    private final Path root;
    public record StoredMedia(String path, String hash) { }
    public MediaStore(@Value("${app.media-dir}") String directory) throws IOException {
        root = Path.of(directory).toAbsolutePath().normalize();
        Files.createDirectories(root);
    }
    // Streams to disk instead of buffering the whole upload in memory; the
    // multipart limit already bounds size, the copy cap guards a missing length.
    public StoredMedia save(MultipartFile upload) throws IOException {
        if (upload.isEmpty() || upload.getSize() > MAX_BYTES) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "文件为空或超过100MB");
        }
        Path staging = root.resolve(UUID.randomUUID() + ".uploading");
        try {
            copy(upload, staging);
            String extension;
            try {
                extension = validate(staging);
            } catch (IOException invalidImage) {
                throw new BusinessException(HttpStatus.BAD_REQUEST, "媒体文件损坏或无法解码");
            }
            Path stored = root.resolve(staging.getFileName().toString().replace(".uploading", extension));
            Files.move(staging, stored);
            return new StoredMedia(stored.toString(), hash(stored));
        } finally {
            Files.deleteIfExists(staging);
        }
    }
    private void copy(MultipartFile upload, Path destination) throws IOException {
        try (var input = upload.getInputStream();
             var output = new BufferedOutputStream(Files.newOutputStream(destination))) {
            byte[] buffer = new byte[64 * 1024];
            long total = 0;
            int read;
            while ((read = input.read(buffer)) != -1) {
                total += read;
                if (total > MAX_BYTES) {
                    throw new BusinessException(HttpStatus.BAD_REQUEST, "文件为空或超过100MB");
                }
                output.write(buffer, 0, read);
            }
        }
    }
    private String validate(Path file) throws IOException {
        byte[] head = new byte[12];
        try (var input = Files.newInputStream(file)) {
            if (input.readNBytes(head, 0, head.length) < head.length) {
                throw new BusinessException(HttpStatus.BAD_REQUEST, "仅支持JPEG、PNG或MP4");
            }
        }
        if (head[4] == 'f' && head[5] == 't' && head[6] == 'y' && head[7] == 'p') {
            return ".mp4";
        }
        if (Files.size(file) > 20L * 1024 * 1024) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "图片不能超过20MB");
        }
        try (var input = ImageIO.createImageInputStream(file.toFile())) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                throw new BusinessException(HttpStatus.BAD_REQUEST, "仅支持JPEG、PNG或MP4");
            }
            var reader = readers.next();
            try {
                reader.setInput(input);
                String format = reader.getFormatName().toLowerCase(java.util.Locale.ROOT);
                if (!SetHolder.FORMATS.contains(format)
                        || (long) reader.getWidth(0) * reader.getHeight(0) > 20000000L) {
                    throw new BusinessException(HttpStatus.BAD_REQUEST, "图片格式或像素尺寸不受支持");
                }
                BufferedImage decoded = reader.read(0);
                if (decoded == null) {
                    throw new IOException("Image decoder returned no pixels");
                }
                return format.equals("png") ? ".png" : ".jpg";
            } finally {
                reader.dispose();
            }
        }
    }
    private String hash(Path file) throws IOException {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            try (var input = Files.newInputStream(file)) {
                byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = input.read(buffer)) != -1) {
                    digest.update(buffer, 0, read);
                }
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }
    public void delete(String file) throws IOException {
        Path target = Path.of(file).toAbsolutePath().normalize();
        if (!target.startsWith(root)) {
            throw new IllegalArgumentException("Media path outside storage");
        }
        Files.deleteIfExists(target);
    }
    private static final class SetHolder {
        private static final java.util.Set<String> FORMATS = java.util.Set.of("jpeg", "jpg", "png");
    }
}
