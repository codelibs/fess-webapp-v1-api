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

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import org.codelibs.core.misc.Pair;
import org.codelibs.fess.entity.SearchRequestParams;
import org.codelibs.fess.helper.SearchHelper;
import org.codelibs.fess.mylasta.action.FessUserBean;
import org.codelibs.fess.mylasta.direction.FessConfig;
import org.codelibs.fess.plugin.webapp.v1_api.UnitWebappTestCase;
import org.codelibs.fess.util.BooleanFunction;
import org.codelibs.fess.util.ComponentUtil;
import org.dbflute.optional.OptionalThing;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;

import jakarta.servlet.http.HttpServletResponse;

/**
 * Tests the keyword limit of {@link ScrollSearchHandler}, against a search helper that records the call.
 */
public class ScrollSearchHandlerTest extends UnitWebappTestCase {

    private static final int MAX_LENGTH = 10;

    private static final int MAX_ARRAY_SIZE = 2;

    @Override
    protected void setUp(final TestInfo testInfo) throws Exception {
        super.setUp(testInfo);
        ComponentUtil.setFessConfig(new FessConfig.SimpleImpl() {
            private static final long serialVersionUID = 1L;

            @Override
            public boolean isAcceptedSearchReferer(final String referer) {
                return true;
            }

            @Override
            public boolean isApiSearchScroll() {
                return true;
            }

            @Override
            public List<Pair<String, String>> getApiJsonResponseHeaderList() {
                return List.of();
            }

            @Override
            public int getApiParamMaxLengthOrDefault() {
                return MAX_LENGTH;
            }

            @Override
            public int getApiParamMaxArraySizeOrDefault() {
                return MAX_ARRAY_SIZE;
            }

            @Override
            public String getIndexFieldTag() {
                return "tag";
            }
        });
    }

    @Test
    public void test_handle_refusesAKeywordOverTheLimit() throws Exception {
        final Capturing handler = scroll("a".repeat(MAX_LENGTH + 1));
        assertEquals(HttpServletResponse.SC_BAD_REQUEST, handler.status);
        assertEquals("\"message\":\"q exceeds the maximum length of " + MAX_LENGTH + "\"", handler.body);
        assertFalse("the search must not run", handler.scrolled);
    }

    @Test
    public void test_handle_scrollsAKeywordAtTheLimit() throws Exception {
        final Capturing handler = scroll("a".repeat(MAX_LENGTH));
        assertTrue(handler.scrolled);
        assertEquals(-1, handler.status);
    }

    @Test
    public void test_handle_refusesAnExtraQueryOverTheLimit() throws Exception {
        final Capturing handler = scroll(request -> request.setParameterValues("ex_q", new String[] { "a", "b".repeat(MAX_LENGTH + 1) }));
        assertEquals(HttpServletResponse.SC_BAD_REQUEST, handler.status);
        assertEquals("\"message\":\"ex_q exceeds the maximum length of " + MAX_LENGTH + "\"", handler.body);
        assertFalse("the search must not run", handler.scrolled);
    }

    @Test
    public void test_handle_refusesMoreExtraQueriesThanTheLimit() throws Exception {
        final Capturing handler = scroll(request -> request.setParameterValues("ex_q", new String[] { "a", "b", "c" }));
        assertEquals(HttpServletResponse.SC_BAD_REQUEST, handler.status);
        assertEquals("\"message\":\"ex_q exceeds the maximum number of values: " + MAX_ARRAY_SIZE + "\"", handler.body);
        assertFalse("the search must not run", handler.scrolled);
    }

    @Test
    public void test_handle_scrollsExtraQueriesAtBothLimits() throws Exception {
        final Capturing handler =
                scroll(request -> request.setParameterValues("ex_q", new String[] { "a".repeat(MAX_LENGTH), "b".repeat(MAX_LENGTH) }));
        assertTrue(handler.scrolled);
        assertEquals(-1, handler.status);
    }

    @Test
    public void test_handle_refusesAConditionOverTheLimit() throws Exception {
        final Capturing handler = scroll(request -> request.setParameter("as.q", "a".repeat(MAX_LENGTH + 1)));
        assertEquals(HttpServletResponse.SC_BAD_REQUEST, handler.status);
        assertEquals("\"message\":\"as.q exceeds the maximum length of " + MAX_LENGTH + "\"", handler.body);
        assertFalse("the search must not run", handler.scrolled);
    }

    @Test
    public void test_handle_scrollsAConditionAtTheLimit() throws Exception {
        final Capturing handler = scroll(request -> request.setParameter("as.q", "a".repeat(MAX_LENGTH)));
        assertTrue(handler.scrolled);
        assertEquals(-1, handler.status);
    }

    @Test
    public void test_handle_omitsTheRawTagField() throws Exception {
        final StringWriter out = new StringWriter();
        scroll("fess", Map.of("title", "a", "tag", List.of("dGFnMQ:b3duZXI")), out);
        assertEquals("{\"title\":\"a\"}\n", out.toString());
    }

    private Capturing scroll(final String q) throws Exception {
        return scroll(q, null, new StringWriter());
    }

    private Capturing scroll(final Consumer<MockHttpRequest> parameters) throws Exception {
        return scroll(request -> {
            request.setParameter("q", "fess");
            parameters.accept(request);
        }, null, new StringWriter());
    }

    private Capturing scroll(final String q, final Map<String, Object> doc, final StringWriter out) throws Exception {
        return scroll(request -> request.setParameter("q", q), doc, out);
    }

    private Capturing scroll(final Consumer<MockHttpRequest> parameters, final Map<String, Object> doc, final StringWriter out)
            throws Exception {
        final Capturing handler = new Capturing();
        ComponentUtil.register(new SearchHelper() {
            @Override
            public long scrollSearch(final SearchRequestParams params, final BooleanFunction<Map<String, Object>> cursorConsumer,
                    final OptionalThing<FessUserBean> userBean) {
                handler.scrolled = true;
                if (doc != null) {
                    cursorConsumer.apply(doc);
                }
                return 0;
            }
        }, "searchHelper");
        final MockHttpRequest request = new MockHttpRequest();
        request.setServletPath("/api/v1/documents/all");
        parameters.accept(request);
        final HttpServletResponse response =
                (HttpServletResponse) java.lang.reflect.Proxy.newProxyInstance(ScrollSearchHandlerTest.class.getClassLoader(),
                        new Class<?>[] { HttpServletResponse.class }, (proxy, method, args) -> {
                            if ("getWriter".equals(method.getName())) {
                                return new PrintWriter(out);
                            }
                            return null;
                        });
        handler.handle(request, response, null);
        return handler;
    }

    private static class Capturing extends ScrollSearchHandler {
        private int status = -1;
        private String body;
        private boolean scrolled;

        @Override
        protected void writeJsonResponse(final int status, final String body) {
            this.status = status;
            this.body = body;
        }

        @Override
        protected void writeJsonResponse(final int status, final Throwable t) {
            this.status = status;
            body = String.valueOf(t);
        }
    }
}
