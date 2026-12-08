/*
 * Copyright (c) 2022-present Charles7c Authors. All Rights Reserved.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package top.continew.admin.it.system;

import static org.assertj.core.api.Assertions.assertThat;

import cn.dev33.satoken.SaManager;
import cn.dev33.satoken.context.SaTokenContext;
import cn.dev33.satoken.context.SaTokenContextForThreadLocal;
import cn.dev33.satoken.context.mock.SaTokenContextMockUtil;
import cn.dev33.satoken.stp.StpUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import top.continew.admin.common.context.UserContext;
import top.continew.admin.common.context.UserContextHolder;
import top.continew.admin.it.BaseIntegrationTest;
import top.continew.admin.system.model.entity.FileDO;
import top.continew.admin.system.model.req.MultipartUploadCreateReq;
import top.continew.admin.system.model.resp.file.MultipartUploadCreateResp;
import top.continew.admin.system.service.FileRecycleService;
import top.continew.admin.system.service.FileService;
import top.continew.admin.system.service.MultipartUploadService;
import top.continew.admin.system.service.StorageService;
import top.continew.starter.storage.core.FileStorageService;
import top.continew.starter.storage.domain.model.resp.FileInfo;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * 真实存储介质的命名、回收站与分片往返验证。
 *
 * @author seewis
 * @since 5.0.0
 */
class FileStorageIntegrationTest extends BaseIntegrationTest {

    private static final long STORAGE_ID = 990020L;
    private static final String STORAGE_CODE = "it_storage_roundtrip";

    @TempDir
    private Path directory;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private StorageService storageService;
    @Autowired
    private FileService fileService;
    @Autowired
    private FileRecycleService recycleService;
    @Autowired
    private FileStorageService fileStorageService;
    @Autowired
    private MultipartUploadService multipartService;

    private SaTokenContext previousContext;

    @BeforeEach
    void prepare() {
        previousContext = SaManager.getSaTokenContext();
        SaManager.setSaTokenContext(new SaTokenContextForThreadLocal());
        SaTokenContextMockUtil.setMockContext();
        StpUtil.login(1L);
        UserContext context = new UserContext();
        context.setId(1L);
        UserContextHolder.setContext(context, false);
        jdbc.update("INSERT INTO sys_storage (id, name, code, type, bucket_name, domain, "
            + "recycle_bin_enabled, recycle_bin_path, is_default, status, create_user, create_time) "
            + "VALUES (?, 'test storage', ?, 1, ?, 'http://storage.test/', b'1', "
            + "'.recycle/', b'0', 1, 1, NOW())", STORAGE_ID, STORAGE_CODE, directory + "/");
        storageService.load(storageService.getById(STORAGE_ID));
    }

    @AfterEach
    void cleanup() {
        jdbc.update("DELETE FROM sys_file WHERE storage_id = ?", STORAGE_ID);
        jdbc.update("UPDATE sys_storage SET is_default = b'1' WHERE id = 1");
        jdbc.update("DELETE FROM sys_storage WHERE id = ?", STORAGE_ID);
        fileStorageService.defaultStorage("local_dev");
        fileStorageService.unload(STORAGE_CODE);
        StpUtil.logout(1L);
        SaTokenContextMockUtil.clearContext();
        SaManager.setSaTokenContext(previousContext);
        UserContextHolder.clearContext();
    }

    @Test
    void sameNameFilesRemainIndependentAcrossRecycleRoundtrip() throws Exception {
        FileInfo first = upload("same.txt", "first");
        FileInfo second = upload("same.txt", "second");
        assertThat(first.getName()).isNotEqualTo(second.getName());
        assertThat(first.getOriginalFileName()).isEqualTo("same.txt");
        Path firstPath = directory.resolve(first.getPath());
        Path secondPath = directory.resolve(second.getPath());
        assertThat(Files.readString(firstPath)).isEqualTo("first");
        assertThat(Files.readString(secondPath)).isEqualTo("second");
        Long id = Long.valueOf(first.getFileId());
        fileService.delete(List.of(id));
        assertThat(firstPath).doesNotExist();
        assertThat(Files.readString(secondPath)).isEqualTo("second");
        recycleService.restore(id);
        assertThat(Files.readString(firstPath)).isEqualTo("first");
        fileService.delete(List.of(id));
        recycleService.delete(id);
        assertThat(firstPath).doesNotExist();
        assertThat(Files.readString(secondPath)).isEqualTo("second");
    }

    @Test
    void multipartPreservesOriginalNameAndContent() throws Exception {
        jdbc.update("UPDATE sys_storage SET is_default = (id = ?)", STORAGE_ID);
        fileStorageService.defaultStorage(STORAGE_CODE);
        byte[] content = "multipart content".getBytes(StandardCharsets.UTF_8);
        MultipartUploadCreateReq req = new MultipartUploadCreateReq();
        req.setFileName("original.txt");
        req.setFileMd5("7111608a26be25323f6794034ad49215");
        req.setFileSize((long) content.length);
        req.setParentPath("/multipart");
        req.setContentType("text/plain");
        MultipartUploadCreateResp init = multipartService.initMultipartUpload(req);
        assertThat(init.getFileName()).isNotEqualTo(req.getFileName());
        assertThat(init.getOriginalFileName()).isEqualTo(req.getFileName());
        multipartService.uploadPart(new MockMultipartFile("file", content),
            init.getUploadId(), 1, init.getPath());
        FileDO completed = multipartService.completeMultipartUpload(init.getUploadId());
        assertThat(completed.getOriginalName()).isEqualTo(req.getFileName());
        assertThat(Files.readAllBytes(directory.resolve(completed.getPath().substring(1))))
            .containsExactly(content);
    }

    @Test
    void storedPathResolvesUsingOwningStorageAfterDefaultSwitch() throws Exception {
        jdbc.update("UPDATE sys_storage SET is_default = (id = ?)", STORAGE_ID);
        FileInfo uploaded = upload("avatar.txt", "avatar");
        jdbc.update("UPDATE sys_storage SET is_default = (id = 1)");
        String path = "/" + uploaded.getPath();
        assertThat(fileService.resolveUrl(path)).isEqualTo(uploaded.getUrl());
    }

    private FileInfo upload(String name, String value) throws IOException {
        return fileService.upload(new MockMultipartFile("file", name, "text/plain",
            value.getBytes(StandardCharsets.UTF_8)), "/files", STORAGE_CODE);
    }
}
