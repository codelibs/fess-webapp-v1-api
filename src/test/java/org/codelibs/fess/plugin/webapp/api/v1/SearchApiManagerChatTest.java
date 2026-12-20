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
package org.codelibs.fess.plugin.webapp.api.v1;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import org.codelibs.fess.helper.AccessTokenHelper;
import org.codelibs.fess.plugin.webapp.api.v1.handler.ChatHandler;
import org.codelibs.fess.plugin.webapp.v1_api.UnitWebappTestCase;
import org.codelibs.fess.util.ComponentUtil;
import org.junit.jupiter.api.Test;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Tests for the checks {@link SearchApiManager#serveChat} makes around a chat handler.
 */
public class SearchApiManagerChatTest extends UnitWebappTestCase {

    private static class Chat extends SearchApiManager {
        String tokenError;
        int max = 3;
        int running;
        final List<String> events = new ArrayList<>();

        @Override
        protected String getAccessTokenError(final HttpServletRequest request) {
            return tokenError;
        }

        @Override
        protected int getMaxConcurrentChats() {
            return max;
        }

        @Override
        protected String getChatRateLimitKey(final HttpServletRequest request) {
            return "client";
        }

        @Override
        protected boolean enterChat(final String key, final int limit) {
            if (running >= limit) {
                return false;
            }
            running++;
            return true;
        }

        @Override
        protected void leaveChat(final String key) {
            running--;
        }

        @Override
        protected void writeRefusal(final int status, final String message) {
            events.add("refused " + status);
        }

        void serve() throws IOException, ServletException {
            final HttpServletResponse response = getMockResponse();
            serveChat(new ChatHandler() {
                @Override
                public void handle(final HttpServletRequest req, final HttpServletResponse res, final FilterChain chain)
                        throws IOException {
                    events.add("handled " + running);
                    if (running == 1 && events.size() == 1 && max == 1) {
                        throw new IOException("boom");
                    }
                }
            }, null, response, null);
        }
    }

    private static HttpServletResponse getMockResponse() {
        return (HttpServletResponse) java.lang.reflect.Proxy.newProxyInstance(SearchApiManagerChatTest.class.getClassLoader(),
                new Class<?>[] { HttpServletResponse.class }, (proxy, method, args) -> null);
    }

    @Test
    public void test_unusableAccessTokenIsRefusedBeforeTheHandler() throws Exception {
        final Chat chat = new Chat();
        chat.tokenError = "invalid_token";
        chat.serve();
        assertEquals("[refused 401]", chat.events.toString());
    }

    @Test
    public void test_chatOverTheConcurrentLimitIsRefused() throws Exception {
        final Chat chat = new Chat();
        chat.running = 3;
        chat.serve();
        assertEquals("[refused 429]", chat.events.toString());
        assertEquals(3, chat.running);
    }

    @Test
    public void test_slotIsGivenBack_evenWhenTheHandlerFails() throws Exception {
        final Chat chat = new Chat();
        chat.max = 1;
        org.junit.jupiter.api.Assertions.assertThrows(IOException.class, chat::serve);
        assertEquals(0, chat.running);
    }

    @Test
    public void test_noSlotIsTaken_whenTheLimitIsOff() throws Exception {
        final Chat chat = new Chat();
        chat.max = 0;
        chat.serve();
        assertEquals("[handled 0]", chat.events.toString());
        assertEquals(0, chat.running);
    }

    @Test
    public void test_malformedAuthorizationHeaderIsAnUnusableToken() {
        ComponentUtil.register(new AccessTokenHelper(), "accessTokenHelper");
        final HttpServletRequest request =
                (HttpServletRequest) java.lang.reflect.Proxy.newProxyInstance(SearchApiManagerChatTest.class.getClassLoader(),
                        new Class<?>[] { HttpServletRequest.class },
                        (proxy, method, args) -> "getHeader".equals(method.getName()) ? "Bearer" : null);
        assertEquals("invalid_request", new SearchApiManager().getAccessTokenError(request));
    }
}
