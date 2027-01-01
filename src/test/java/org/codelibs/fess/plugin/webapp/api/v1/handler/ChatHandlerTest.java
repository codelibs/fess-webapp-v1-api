/*
 * Copyright 2012-2025 CodeLibs Project and the Others.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND,
 * either express or implied. See the License for the specific language
 * governing permissions and limitations under the License.
 */
package org.codelibs.fess.plugin.webapp.api.v1.handler;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.codelibs.fess.chat.ChatClient;
import org.codelibs.fess.chat.ChatClient.ChatResult;
import org.codelibs.fess.exception.FessSystemException;
import org.codelibs.fess.exception.SearchEngineUnavailableException;
import org.codelibs.fess.helper.ChatApiHelper;
import org.codelibs.fess.mylasta.direction.FessConfig;
import org.codelibs.fess.plugin.webapp.v1_api.UnitWebappTestCase;
import org.codelibs.fess.util.ComponentUtil;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;

import jakarta.servlet.http.HttpServletResponse;

/**
 * Tests for how {@link ChatHandler} reports a chat that failed.
 */
public class ChatHandlerTest extends UnitWebappTestCase {

    private static class Answer {
        private int status = -1;
        private Map<String, Object> body;
        private final List<String> headers = new ArrayList<>();
    }

    @Override
    protected void setUp(final TestInfo testInfo) throws Exception {
        super.setUp(testInfo);
        ComponentUtil.setFessConfig(new FessConfig.SimpleImpl() {
            private static final long serialVersionUID = 1L;

            @Override
            public int getApiParamMaxArraySizeOrDefault() {
                return 100;
            }

            @Override
            public int getApiParamMaxLengthOrDefault() {
                return 100;
            }

            @Override
            public String getOrDefault(final String propertyKey, final String defaultValue) {
                return defaultValue;
            }

            @Override
            public String getSystemProperty(final String key, final String defaultValue) {
                return defaultValue;
            }
        });
        ComponentUtil.register(new ChatApiHelper() {
            @Override
            public String getUserId() {
                return "user";
            }
        }, "chatApiHelper");
    }

    private Answer chatFailingWith(final RuntimeException failure) throws Exception {
        ComponentUtil.register(new ChatClient() {
            @Override
            public ChatResult chat(final String sessionId, final String userMessage, final String userId) {
                throw failure;
            }
        }, "chatClient");

        final Answer answer = new Answer();
        final HttpServletResponse response = (HttpServletResponse) Proxy.newProxyInstance(ChatHandlerTest.class.getClassLoader(),
                new Class<?>[] { HttpServletResponse.class }, (proxy, method, args) -> {
                    if ("setHeader".equals(method.getName())) {
                        answer.headers.add(args[0] + ": " + args[1]);
                    }
                    return null;
                });
        final MockHttpRequest request = new MockHttpRequest();
        request.setMethod("POST");
        request.setParameter("message", "hello");
        new ChatHandler() {
            @Override
            protected void writeJsonResponse(final HttpServletResponse res, final int status, final Map<String, Object> data) {
                answer.status = status;
                answer.body = data;
            }
        }.handle(request, response, null);
        return answer;
    }

    @Test
    public void test_unavailableSearchIsServiceUnavailable() throws Exception {
        final Answer answer = chatFailingWith(new SearchEngineUnavailableException("The index to search is closed.", null));

        assertEquals(HttpServletResponse.SC_SERVICE_UNAVAILABLE, answer.status);
        assertEquals(Map.of("status", "error", "message", "Search engine is temporarily unable to process the request"), answer.body);
        assertEquals(List.of("Retry-After: 5"), answer.headers);
    }

    @Test
    public void test_otherFailureIsAnInternalServerError() throws Exception {
        final Answer answer = chatFailingWith(new FessSystemException("boom"));

        assertEquals(HttpServletResponse.SC_INTERNAL_SERVER_ERROR, answer.status);
        assertEquals(Map.of("status", "error", "message", "Internal server error"), answer.body);
        assertEquals(List.of(), answer.headers);
    }
}
