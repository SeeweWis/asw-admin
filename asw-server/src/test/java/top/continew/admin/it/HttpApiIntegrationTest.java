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

package top.continew.admin.it;

import static org.assertj.core.api.Assertions.assertThat;

import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import top.continew.admin.common.config.RsaProperties;
import top.continew.admin.common.constant.CacheConstants;
import top.continew.starter.cache.redisson.util.RedisUtils;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.spec.X509EncodedKeySpec;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import javax.crypto.Cipher;

/**
 * 真实 HTTP 登录、刷新、注销及未认证边界。
 *
 * @author seewis
 * @since 5.0.0
 */
class HttpApiIntegrationTest extends BaseIntegrationTest {

    private static final String CLIENT_ID = "ef51c9a3e9046c4f2ea45142c8a8344a";

    @Value("${local.server.port}")
    private int port;

    @Test
    void loginRefreshAndLogoutUseActualHttpContract() throws Exception {
        String base = "http://localhost:" + port;
        CookieManager cookies = new CookieManager(null, CookiePolicy.ACCEPT_ALL);
        HttpClient client = HttpClient.newBuilder().cookieHandler(cookies)
            .connectTimeout(Duration.ofSeconds(10)).build();
        JSONObject captcha = body(send(client, base, "/captcha/image", null, null))
            .getJSONObject("data");
        String uuid = captcha.getStr("uuid");
        String answer = RedisUtils.get(CacheConstants.CAPTCHA_KEY_PREFIX + uuid);
        assertThat(answer).isNotBlank();
        JSONObject login = body(send(client, base, "/auth/login", Map.of(
            "clientId", CLIENT_ID, "authType", "ACCOUNT", "username", "admin",
            "password", encryptPassword(), "uuid", uuid, "captcha", answer), null));
        assertThat(login.getStr("code")).isEqualTo("0");
        String token = login.getJSONObject("data").getStr("accessToken");
        assertThat(token).isNotBlank();
        assertThat(cookies.getCookieStore().getCookies())
            .anySatisfy(cookie -> assertThat(cookie.isHttpOnly()).isTrue());
        assertThat(body(send(client, base, "/auth/user/route", null, token)).getStr("code"))
            .isEqualTo("0");
        JSONObject refreshed = body(send(client, base, "/auth/refresh", Map.of(), null));
        assertThat(refreshed.getStr("code")).isEqualTo("0");
        String newToken = refreshed.getJSONObject("data").getStr("accessToken");
        assertThat(newToken).isNotBlank();
        assertThat(body(send(client, base, "/auth/logout", Map.of(), newToken)).getStr("code"))
            .isEqualTo("0");
        assertThat(send(client, base, "/auth/user/info", null, newToken).statusCode())
            .isEqualTo(401);
    }

    @Test
    void protectedApiRejectsAnonymousRequest() throws Exception {
        HttpResponse<String> response = send(HttpClient.newHttpClient(),
            "http://localhost:" + port, "/auth/user/info", null, null);
        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(body(response).getStr("code")).isEqualTo("401");
    }

    private HttpResponse<String> send(HttpClient client, String base, String path,
        Map<String, String> data, String token) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(base + path))
            .timeout(Duration.ofSeconds(20)).header("clientid", CLIENT_ID)
            .header("Origin", base);
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        if (data != null) {
            request.header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(JSONUtil.toJsonStr(data)));
        }
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private JSONObject body(HttpResponse<String> response) {
        return JSONUtil.parseObj(response.body());
    }

    private String encryptPassword() throws Exception {
        Cipher cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding");
        cipher.init(Cipher.ENCRYPT_MODE, KeyFactory.getInstance("RSA").generatePublic(
            new X509EncodedKeySpec(Base64.getDecoder().decode(RsaProperties.publicKey()))));
        return Base64.getEncoder().encodeToString(cipher.doFinal(
            "admin123".getBytes(StandardCharsets.UTF_8)));
    }
}
