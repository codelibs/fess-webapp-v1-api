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

import org.codelibs.fess.entity.SearchRequestParams.SearchRequestType;
import org.codelibs.fess.helper.PopularWordHelper;
import org.codelibs.fess.helper.VirtualHostHelper;
import org.codelibs.fess.mylasta.direction.FessConfig;
import org.codelibs.fess.plugin.webapp.v1_api.UnitWebappTestCase;
import org.codelibs.fess.suggest.request.suggest.SuggestRequestBuilder;
import org.codelibs.fess.util.ComponentUtil;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;

public class VirtualHostTagTest extends UnitWebappTestCase {

    private final List<Object[]> popularWordCalls = new ArrayList<>();

    @Override
    protected void setUp(final TestInfo testInfo) throws Exception {
        super.setUp(testInfo);
        ComponentUtil.setFessConfig(new FessConfig.SimpleImpl() {
            private static final long serialVersionUID = 1L;

            @Override
            public boolean isWebApiPopularWord() {
                return true;
            }

            @Override
            public int getApiParamMaxLengthOrDefault() {
                return 1000;
            }

            @Override
            public int getApiParamMaxArraySizeOrDefault() {
                return 100;
            }
        });
        ComponentUtil.register(new VirtualHostHelper() {
            @Override
            public String getVirtualHostKey() {
                return "vhost1";
            }
        }, "virtualHostHelper");
        ComponentUtil.register(new PopularWordHelper() {
            @Override
            public List<String> getWordList(final SearchRequestType searchRequestType, final String seed, final String[] tags,
                    final String[] roles, final String[] fields, final String[] excludes, final String requiredTag) {
                popularWordCalls.add(new Object[] { tags, requiredTag });
                return List.of();
            }
        }, "popularWordHelper");
    }

    @Test
    public void test_popularWords_virtualHostIsRequiredBesideTheLabels() throws Exception {
        final MockHttpRequest request = new MockHttpRequest();
        request.setParameter("label", "label1");
        final PopularWordHandler handler = new PopularWordHandler() {
            @Override
            protected void writeJsonResponse(final int status, final String body) {
                // nothing is written
            }
        };

        handler.handle(request, null, null);

        assertEquals(1, popularWordCalls.size());
        Assertions.assertArrayEquals(new String[] { "label1" }, (String[]) popularWordCalls.get(0)[0]);
        assertEquals("vhost1", popularWordCalls.get(0)[1]);
    }

    @Test
    public void test_suggest_virtualHostIsRequiredBesideTheLabels() {
        final List<String> filters = new ArrayList<>();
        final SuggestRequestBuilder builder = new SuggestRequestBuilder(null, null, null) {
            @Override
            public SuggestRequestBuilder addTag(final String tag) {
                filters.add("any:" + tag);
                return this;
            }

            @Override
            public SuggestRequestBuilder addRequiredTag(final String tag) {
                filters.add("required:" + tag);
                return this;
            }
        };

        new SuggestHandler().addTagFilters(builder, new String[] { "label1" }, "vhost1");

        assertEquals(List.of("any:label1", "required:vhost1"), filters);
    }
}
