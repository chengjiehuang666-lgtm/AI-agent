package com.knova.document;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

/**
 * 本地文件存储（简单实现，不过度抽象）。
 * 文件名加 UUID 前缀防重名覆盖；后续换 MinIO/S3 时替换本类即可，上层只认返回的路径。
 */
@Component
public class FileStorage {
    private final Path uploadDir;

    public FileStorage(@Value("${knova.file.upload-dir:./data/uploads}") String uploadDir) {
        this.uploadDir = Path.of(uploadDir).toAbsolutePath().normalize();
    }

    /** 保存上传文件，返回落盘绝对路径。 */
    public Path save(MultipartFile file) throws IOException {
        Files.createDirectories(uploadDir);
        String original = file.getOriginalFilename() == null ? "file" : Path.of(file.getOriginalFilename()).getFileName().toString();
        Path target = uploadDir.resolve(UUID.randomUUID() + "_" + original);
        file.transferTo(target);
        return target;
    }

    public void deleteQuietly(String path) {
        try {
            if (path != null) Files.deleteIfExists(Path.of(path));
        } catch (IOException ignored) {
            // 删文件失败不阻断删记录，留日志排查即可（骨架阶段先忽略）
        }
    }
}
