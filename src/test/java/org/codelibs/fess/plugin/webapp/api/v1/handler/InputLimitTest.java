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

import org.codelibs.fess.api.v2.handlers.InvalidRequestParameterException;
import org.codelibs.fess.entity.SearchRequestParams.SearchRequestType;
import org.codelibs.fess.helper.LabelTypeHelper;
import org.codelibs.fess.mylasta.direction.FessConfig;
import org.codelibs.fess.plugin.webapp.v1_api.UnitWebappTestCase;
import org.codelibs.fess.util.ComponentUtil;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;

/**
 * Tests for the input limits of the suggest and popular words handlers, and for the label list of the chat.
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
}
