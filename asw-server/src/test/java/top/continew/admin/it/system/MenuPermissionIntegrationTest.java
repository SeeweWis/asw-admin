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

import cn.dev33.satoken.session.SaSession;
import cn.dev33.satoken.stp.StpUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import top.continew.admin.common.context.UserContext;
import top.continew.admin.it.BaseIntegrationTest;
import top.continew.admin.system.service.MenuService;

import java.util.List;
import java.util.Set;

/**
 * 菜单删除与会话撤权的事务边界。
 *
 * @author seewis
 * @since 5.0.0
 */
class MenuPermissionIntegrationTest extends BaseIntegrationTest {

    private static final long ROLE_ID = 990010L;
    private static final long USER_ID = 990011L;
    private static final long MENU_ID = 990012L;
    private static final String PERMISSION = "probe:menu:delete";

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private MenuService menuService;
    @Autowired
    private TransactionTemplate transaction;

    @BeforeEach
    void prepare() {
        jdbc.update("INSERT INTO sys_role (id, name, code, data_scope, create_user, create_time) "
            + "VALUES (?, 'probe role', 'probe_role', 1, 1, NOW())", ROLE_ID);
        jdbc.update("INSERT INTO sys_user (id, username, nickname, dept_id, create_time) "
            + "VALUES (?, 'probe_menu_user', 'probe user', 1, NOW())", USER_ID);
        jdbc.update("INSERT INTO sys_user_role (user_id, role_id) VALUES (?, ?)", USER_ID, ROLE_ID);
        jdbc.update("INSERT INTO sys_menu (id, title, type, permission, create_user, create_time) "
            + "VALUES (?, 'probe permission', 3, ?, 1, NOW())", MENU_ID, PERMISSION);
        jdbc.update("INSERT INTO sys_role_menu (role_id, menu_id) VALUES (?, ?)", ROLE_ID, MENU_ID);
        UserContext context = new UserContext();
        context.setId(USER_ID);
        context.setPermissions(Set.of(PERMISSION));
        StpUtil.getSessionByLoginId(USER_ID).set(SaSession.USER, context);
    }

    @AfterEach
    void cleanup() {
        StpUtil.getSessionByLoginId(USER_ID, false).logout();
        jdbc.update("DELETE FROM sys_role_menu WHERE role_id = ?", ROLE_ID);
        jdbc.update("DELETE FROM sys_user_role WHERE user_id = ?", USER_ID);
        jdbc.update("DELETE FROM sys_menu WHERE id = ?", MENU_ID);
        jdbc.update("DELETE FROM sys_user WHERE id = ?", USER_ID);
        jdbc.update("DELETE FROM sys_role WHERE id = ?", ROLE_ID);
    }

    @Test
    void commitRemovesLinksAndOnlinePermission() {
        menuService.delete(List.of(MENU_ID));
        assertThat(linkCount()).isZero();
        assertThat(sessionPermissions()).doesNotContain(PERMISSION);
    }

    @Test
    void rollbackKeepsLinksAndOnlinePermission() {
        transaction.executeWithoutResult(status -> {
            menuService.delete(List.of(MENU_ID));
            assertThat(linkCount()).isZero();
            assertThat(sessionPermissions()).contains(PERMISSION);
            status.setRollbackOnly();
        });
        assertThat(linkCount()).isEqualTo(1);
        assertThat(sessionPermissions()).contains(PERMISSION);
    }

    private Integer linkCount() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM sys_role_menu WHERE role_id = ?",
            Integer.class, ROLE_ID);
    }

    private Set<String> sessionPermissions() {
        return StpUtil.getSessionByLoginId(USER_ID, false)
            .getModel(SaSession.USER, UserContext.class).getPermissions();
    }
}
