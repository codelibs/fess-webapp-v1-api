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

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.codelibs.core.misc.Pair;
import org.codelibs.fess.api.v2.handlers.InvalidRequestParameterException;
import org.codelibs.fess.chat.ChatClient;
import org.codelibs.fess.chat.ChatPhaseCallback;
import org.codelibs.fess.entity.ChatMessage;
import org.codelibs.fess.entity.FacetQueryView;
import org.codelibs.fess.entity.SearchRequestParams.SearchRequestType;
import org.codelibs.fess.helper.ChatApiHelper;
import org.codelibs.fess.helper.LabelTypeHelper;
import org.codelibs.fess.helper.ViewHelper;
import org.codelibs.fess.mylasta.direction.FessConfig;
import org.codelibs.fess.plugin.webapp.v1_api.UnitWebappTestCase;
import org.codelibs.fess.util.ComponentUtil;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;

import jakarta.servlet.http.HttpServletResponse;

/**
 * Tests for the input limits of the suggest and popular words handlers and of the extra queries of the chat,
 * and for the label list of the chat.
 */
public class InputLimitTest extends UnitWebappTestCase {

    @Override
    protected void setUp(final TestInfo testInfo) throws Exception {
        super.setUp(testInfo);
        ComponentUtil.setFessConfig(new FessConfig.SimpleImpl() {
            private static final long serialVersionUID = 1L;

            @Override
            public int getApiParamMaxLengthOrDefault() {
                return 10;
            }

            @Override
            public int getApiParamMaxArraySizeOrDefault() {
                return 2;
            }

            @Override
            public int getApiSuggestMaxTermsOrDefault() {
                return 3;
            }

            @Override
            public String getOrDefault(final String propertyKey, final String defaultValue) {
                return defaultValue;
            }

            @Override
            public String getSystemProperty(final String key, final String defaultValue) {
                return defaultValue;
            }

            @Override
            public List<Pair<String, String>> getApiJsonResponseHeaderList() {
                return List.of();
            }
        });
    }

    private static MockHttpRequest request(final String name, final String... values) {
        final MockHttpRequest request = new MockHttpRequest();
        request.setParameterValues(name, values);
        return request;
    }

    @Test
    public void test_suggestLimits() {
        final SuggestHandler handler = new SuggestHandler();
        handler.checkLimits(request("q", "a b c"));
        for (final MockHttpRequest r : List.of(request("q", "a b c d"), request("q", "abcdefghijk"), request("lang", "en", "ja", "fr"),
                request("field", "a", "b", "c"), request("label", "abcdefghijk"))) {
            Assertions.assertThrows(InvalidRequestParameterException.class, () -> handler.checkLimits(r));
        }
    }

    @Test
    public void test_popularWordLimits() {
        final PopularWordHandler handler = new PopularWordHandler();
        handler.checkLimits(request("seed", "abc"));
        for (final MockHttpRequest r : List.of(request("seed", "abcdefghijk"), request("label", "a", "b", "c"),
                request("field", "abcdefghijk"))) {
            Assertions.assertThrows(InvalidRequestParameterException.class, () -> handler.checkLimits(r));
        }
    }

    @Test
    public void test_chatReadsTheLabelsAsAnApiRequest() {
        final List<SearchRequestType> types = new ArrayList<>();
        ComponentUtil.register(new LabelTypeHelper() {
            @Override
            public List<Map<String, String>> getLabelTypeItemList(final SearchRequestType type, final Locale locale) {
                types.add(type);
                return List.of(Map.of("value", "lab1"));
            }
        }, "labelTypeHelper");
        new ChatHandler().parseFieldFilters(request("fields.label", "lab1"));
        // the roles are resolved once per request: with SEARCH the retrieval would lose the permissions of a token
        assertFalse(types.isEmpty());
        assertTrue(types.stream().allMatch(t -> t == SearchRequestType.JSON), types.toString());
    }

    private static final String SESSION_ID = "session";

    private final List<String> chatCalls = new ArrayList<>();

    /**
     * Registers a chat client that records its calls, a facet query view whose queries are the only
     * extra queries the chat accepts, and the user lookup of the chat.
     */
    private void registerChat() {
        ComponentUtil.register(new ChatClient() {
            @Override
            public ChatResult chat(final String sessionId, final String userMessage, final String userId,
                    final Map<String, String[]> fields, final String[] extraQueries) {
                chatCalls.add("chat " + String.join(",", extraQueries));
                return new ChatResult(SESSION_ID, ChatMessage.assistantMessage("answer"), List.of());
            }

            @Override
            public ChatResult streamChatEnhanced(final String sessionId, final String userMessage, final String userId,
                    final Map<String, String[]> fields, final String[] extraQueries, final ChatPhaseCallback callback) {
                chatCalls.add("stream " + String.join(",", extraQueries));
                return new ChatResult(SESSION_ID, ChatMessage.assistantMessage("answer"), List.of());
            }
        }, "chatClient");
        ComponentUtil.register(new ChatApiHelper() {
            @Override
            public String getUserId() {
                return "user";
            }
        }, "chatApiHelper");
        final FacetQueryView view = new FacetQueryView();
        view.setTitle("size");
        view.addQuery("short", "a".repeat(10));
        view.addQuery("other", "b".repeat(10));
        final ViewHelper viewHelper = new ViewHelper();
        viewHelper.addFacetQueryView(view);
        ComponentUtil.register(viewHelper, "viewHelper");
    }

    private static MockHttpRequest chatRequest(final String method, final String... extraQueries) {
        final MockHttpRequest request = new MockHttpRequest();
        request.setMethod(method);
        request.setParameter("message", "hello");
        request.setParameterValues("ex_q", extraQueries);
        return request;
    }

    private static class Answer {
        private int status = -1;
        private Map<String, Object> body;
    }

    private Answer chat(final String... extraQueries) throws Exception {
        final Answer answer = new Answer();
        new ChatHandler() {
            @Override
            protected void writeJsonResponse(final HttpServletResponse response, final int status, final Map<String, Object> data) {
                answer.status = status;
                answer.body = data;
            }
        }.handle(chatRequest("POST", extraQueries), null, null);
        return answer;
    }

    private Answer chatStream(final String... extraQueries) throws Exception {
        final Answer answer = new Answer();
        new ChatStreamHandler() {
            @Override
            protected void writeJsonResponse(final HttpServletResponse response, final int status, final Map<String, Object> data) {
                answer.status = status;
                answer.body = data;
            }
        }.handle(chatRequest("GET", extraQueries), null, null);
        return answer;
    }

    private void assertRefused(final Answer answer, final String message) {
        assertEquals(HttpServletResponse.SC_BAD_REQUEST, answer.status);
        assertEquals(Map.of("status", "error", "message", message), answer.body);
        assertEquals("the chat must not run", List.of(), chatCalls);
    }

    @Test
    public void test_chatRefusesAnExtraQueryOverTheLimit() throws Exception {
        registerChat();
        // the chat reads an extra query only if it is a configured facet query, so such a value would be dropped
        assertRefused(chat("a", "b".repeat(11)), "ex_q exceeds the maximum length of 10");
    }

    @Test
    public void test_chatStreamRefusesAnExtraQueryOverTheLimit() throws Exception {
        registerChat();
        assertRefused(chatStream("a", "b".repeat(11)), "ex_q exceeds the maximum length of 10");
    }

    @Test
    public void test_chatRefusesMoreExtraQueriesThanTheLimit() throws Exception {
        registerChat();
        assertRefused(chat("a", "b", "c"), "ex_q exceeds the maximum number of values: 2");
    }

    @Test
    public void test_chatStreamRefusesMoreExtraQueriesThanTheLimit() throws Exception {
        registerChat();
        assertRefused(chatStream("a", "b", "c"), "ex_q exceeds the maximum number of values: 2");
    }

    @Test
    public void test_chatAnswersExtraQueriesAtTheLimits() throws Exception {
        registerChat();
        final String[] values = { "a".repeat(10), "b".repeat(10) };
        assertEquals(HttpServletResponse.SC_OK, chat(values).status);
        // both values belong to one facet group, so they reach the chat as one OR-joined filter
        assertEquals(List.of("chat " + "a".repeat(10) + " OR " + "b".repeat(10)), chatCalls);
    }
}
