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

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import org.codelibs.fess.entity.SearchRenderData;
import org.codelibs.fess.entity.SearchRequestParams;
import org.codelibs.fess.helper.RelatedContentHelper;
import org.codelibs.fess.helper.RelatedQueryHelper;
import org.codelibs.fess.helper.SearchHelper;
import org.codelibs.fess.mylasta.action.FessUserBean;
import org.codelibs.fess.mylasta.direction.FessConfig;
import org.codelibs.fess.plugin.webapp.v1_api.UnitWebappTestCase;
import org.codelibs.fess.query.QueryFieldConfig;
import org.codelibs.fess.util.ComponentUtil;
import org.dbflute.optional.OptionalThing;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;

import jakarta.servlet.http.HttpServletResponse;

/**
 * Tests what {@link SearchHandler} reports about a result that is not complete, against a
 * search helper that fills the render data directly.
 */
public class SearchHandlerTest extends UnitWebappTestCase {

    private static final int MAX_LENGTH = 10;

    private static final int MAX_ARRAY_SIZE = 2;

    @Override
    protected void setUp(final TestInfo testInfo) throws Exception {
        super.setUp(testInfo);
        ComponentUtil.setFessConfig(new StubFessConfig());
        ComponentUtil.register(new RelatedQueryHelper() {
            @Override
            public String[] getRelatedQueries(final String query) {
                return new String[0];
            }
        }, "relatedQueryHelper");
        ComponentUtil.register(new RelatedContentHelper() {
            @Override
            public String[] getRelatedContents(final String query) {
                return new String[0];
            }
        }, "relatedContentHelper");
    }

    @Test
    public void test_handle_reportsAShardFailure() throws Exception {
        final CapturingSearchHandler handler = search(data -> {
            data.setPartialResults(true);
            data.setShardFailed(true);
        });
        assertEquals(HttpServletResponse.SC_OK, handler.status);
        assertTrue("a failed shard must not be reported as a timeout: " + handler.body,
                handler.body.contains("\"partial\":true,\"timed_out\":false,\"shard_failed\":true"));
    }

    @Test
    public void test_handle_reportsATimeout() throws Exception {
        final CapturingSearchHandler handler = search(data -> {
            data.setPartialResults(true);
            data.setTimedOut(true);
        });
        assertEquals(HttpServletResponse.SC_OK, handler.status);
        assertTrue("a timeout must be reported as a timeout: " + handler.body,
                handler.body.contains("\"partial\":true,\"timed_out\":true,\"shard_failed\":false"));
    }

    @Test
    public void test_handle_reportsNeitherCauseForACompleteResult() throws Exception {
        final CapturingSearchHandler handler = search(data -> {});
        assertEquals(HttpServletResponse.SC_OK, handler.status);
        assertTrue("a complete result names no cause: " + handler.body,
                handler.body.contains("\"partial\":false,\"timed_out\":false,\"shard_failed\":false"));
    }

    @Test
    public void test_handle_refusesAKeywordOverTheLimit() throws Exception {
        final CapturingSearchHandler handler = search("a".repeat(MAX_LENGTH + 1), data -> {});
        assertEquals(HttpServletResponse.SC_BAD_REQUEST, handler.status);
        assertEquals("\"message\":\"q exceeds the maximum length of " + MAX_LENGTH + "\"", handler.body);
        assertFalse("the search must not run", handler.searched);
    }

    @Test
    public void test_handle_servesAKeywordAtTheLimit() throws Exception {
        final CapturingSearchHandler handler = search("a".repeat(MAX_LENGTH), data -> {});
        assertEquals(HttpServletResponse.SC_OK, handler.status);
        assertTrue(handler.searched);
    }

    @Test
    public void test_handle_refusesAnExtraQueryOverTheLimit() throws Exception {
        // the query builder drops an ex_q over query.max.length, which would widen the result
        for (final String[] values : List.of(new String[] { "a".repeat(MAX_LENGTH + 1) },
                new String[] { "a", "b".repeat(MAX_LENGTH + 1) })) {
            final CapturingSearchHandler handler = searchWith(request -> request.setParameterValues("ex_q", values));
            assertEquals(HttpServletResponse.SC_BAD_REQUEST, handler.status);
            assertEquals("\"message\":\"ex_q exceeds the maximum length of " + MAX_LENGTH + "\"", handler.body);
            assertFalse("the search must not run", handler.searched);
        }
    }

    @Test
    public void test_handle_servesAnExtraQueryAtTheLimit() throws Exception {
        final String filter = "a".repeat(MAX_LENGTH);
        final CapturingSearchHandler handler = searchWith(request -> request.setParameterValues("ex_q", new String[] { filter }));
        assertEquals(HttpServletResponse.SC_OK, handler.status);
        assertTrue(handler.searched);
        assertEquals(List.of(filter), List.of(handler.params.getExtraQueries()));
    }

    @Test
    public void test_handle_refusesMoreExtraQueriesThanTheLimit() throws Exception {
        final CapturingSearchHandler handler = searchWith(request -> request.setParameterValues("ex_q", values(MAX_ARRAY_SIZE + 1)));
        assertEquals(HttpServletResponse.SC_BAD_REQUEST, handler.status);
        assertEquals("\"message\":\"ex_q exceeds the maximum number of values: " + MAX_ARRAY_SIZE + "\"", handler.body);
        assertFalse("the search must not run", handler.searched);
    }

    @Test
    public void test_handle_servesAsManyExtraQueriesAsTheLimit() throws Exception {
        final CapturingSearchHandler handler = searchWith(request -> request.setParameterValues("ex_q", values(MAX_ARRAY_SIZE)));
        assertEquals(HttpServletResponse.SC_OK, handler.status);
        assertTrue(handler.searched);
        assertEquals(MAX_ARRAY_SIZE, handler.params.getExtraQueries().length);
    }

    @Test
    public void test_handle_refusesAConditionOverTheLimit() throws Exception {
        // the query builder drops each of these, not shortens it, when it is over query.max.length; any other as.* is bounded too
        for (final String name : List.of("as.q", "as.epq", "as.oq", "as.nq", "as.filetype", "as.sitesearch", "as.timestamp", "as.other")) {
            final CapturingSearchHandler handler = searchWith(request -> request.setParameter(name, "a".repeat(MAX_LENGTH + 1)));
            assertEquals(name, HttpServletResponse.SC_BAD_REQUEST, handler.status);
            assertEquals("\"message\":\"" + name + " exceeds the maximum length of " + MAX_LENGTH + "\"", handler.body);
            assertFalse("the search must not run: " + name, handler.searched);
        }
    }

    @Test
    public void test_handle_refusesAConditionValueOverTheLimit_amongSeveral() throws Exception {
        final CapturingSearchHandler handler =
                searchWith(request -> request.setParameterValues("as.q", new String[] { "a", "b".repeat(MAX_LENGTH + 1) }));
        assertEquals(HttpServletResponse.SC_BAD_REQUEST, handler.status);
        assertEquals("\"message\":\"as.q exceeds the maximum length of " + MAX_LENGTH + "\"", handler.body);
        assertFalse("the search must not run", handler.searched);
    }

    @Test
    public void test_handle_servesAConditionAtTheLimit() throws Exception {
        final String condition = "a".repeat(MAX_LENGTH);
        final CapturingSearchHandler handler = searchWith(request -> request.setParameter("as.q", condition));
        assertEquals(HttpServletResponse.SC_OK, handler.status);
        assertTrue(handler.searched);
        assertEquals(List.of(condition), List.of(handler.params.getConditions().get("q")));
    }

    @Test
    public void test_handle_leavesAnOrdinaryRequestUntouched() throws Exception {
        final CapturingSearchHandler handler = searchWith(request -> {
            request.setParameterValues("ex_q", new String[] { "ext:pdf", "label:a" });
            request.setParameter("as.q", "word");
            request.setParameter("as.filetype", "pdf");
        });
        assertEquals(HttpServletResponse.SC_OK, handler.status);
        assertTrue(handler.searched);
        assertEquals(List.of("ext:pdf", "label:a"), List.of(handler.params.getExtraQueries()));
        assertEquals(List.of("word"), List.of(handler.params.getConditions().get("q")));
        assertEquals(List.of("pdf"), List.of(handler.params.getConditions().get("filetype")));
    }

    @Test
    public void test_handle_omitsTheRawTagField_evenWhenItIsAnApiResponseField() throws Exception {
        ComponentUtil.register(new QueryFieldConfig() {
            @Override
            public boolean isApiResponseField(final String field) {
                return Set.of("title", "tag").contains(field);
            }
        }, "queryFieldConfig");
        final CapturingSearchHandler handler =
                search(data -> data.setDocumentItems(List.of(Map.of("title", "a", "tag", List.of("dGFnMQ:b3duZXI")))));
        assertEquals(HttpServletResponse.SC_OK, handler.status);
        assertTrue("an ordinary field is returned: " + handler.body, handler.body.contains("\"data\":[{\"title\":\"a\"}]"));
        assertFalse("the tag field decodes to a tag name and owner: " + handler.body, handler.body.contains("dGFnMQ"));
    }

    private CapturingSearchHandler search(final Consumer<SearchRenderData> result) throws Exception {
        return search("fess", result);
    }

    private CapturingSearchHandler search(final String q, final Consumer<SearchRenderData> result) throws Exception {
        return search(request -> request.setParameter("q", q), result);
    }

    private CapturingSearchHandler searchWith(final Consumer<MockHttpRequest> parameters) throws Exception {
        return search(request -> {
            request.setParameter("q", "fess");
            parameters.accept(request);
        }, data -> {});
    }

    private static String[] values(final int count) {
        return java.util.stream.IntStream.range(0, count).mapToObj(i -> "v" + i).toArray(String[]::new);
    }

    private CapturingSearchHandler search(final Consumer<MockHttpRequest> parameters, final Consumer<SearchRenderData> result)
            throws Exception {
        final CapturingSearchHandler handler = new CapturingSearchHandler();
        ComponentUtil.register(new SearchHelper() {
            @Override
            public void search(final SearchRequestParams params, final SearchRenderData data, final OptionalThing<FessUserBean> userBean) {
                handler.searched = true;
                handler.params = params;
                data.setDocumentItems(List.of());
                result.accept(data);
            }
        }, "searchHelper");
        final MockHttpRequest request = new MockHttpRequest();
        request.setServletPath("/api/v1/documents");
        parameters.accept(request);
        handler.handle(request, null, null);
        return handler;
    }

    /**
     * Intercepts both response-writing seams so the assertions can read the body without binding
     * a LastaFlute response to the thread.
     */
    private static class CapturingSearchHandler extends SearchHandler {
        private int status = -1;
        private String body;
        private boolean searched;
        private SearchRequestParams params;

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

    /**
     * Only the keys this path reads; {@code FessConfig.SimpleImpl} throws from any other getter
     * without a loaded property object.
     */
    private static class StubFessConfig extends FessConfig.SimpleImpl {
        private static final long serialVersionUID = 1L;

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

        @Override
        public Integer getPagingSearchPageStartAsInteger() {
            return 0;
        }

        @Override
        public Integer getPagingSearchPageSizeAsInteger() {
            return 20;
        }

        @Override
        public Integer getPagingSearchPageMaxSizeAsInteger() {
            return 100;
        }
    }
}
