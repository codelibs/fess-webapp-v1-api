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
import java.util.List;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.codelibs.core.lang.StringUtil;
import org.codelibs.fess.api.BaseApiManager;
import org.codelibs.fess.api.v2.handlers.LoginRateLimiter;
import org.codelibs.fess.mylasta.direction.FessConfig;
import org.codelibs.fess.plugin.webapp.api.v1.handler.AbstractApiHandler;
import org.codelibs.fess.plugin.webapp.api.v1.handler.ApiHandler;
import org.codelibs.fess.plugin.webapp.api.v1.handler.ChatHandler;
import org.codelibs.fess.plugin.webapp.api.v1.handler.ChatStreamHandler;
import org.codelibs.fess.plugin.webapp.api.v1.handler.FavoriteHandler;
import org.codelibs.fess.plugin.webapp.api.v1.handler.FavoritesHandler;
import org.codelibs.fess.plugin.webapp.api.v1.handler.LabelHandler;
import org.codelibs.fess.plugin.webapp.api.v1.handler.PingHandler;
import org.codelibs.fess.plugin.webapp.api.v1.handler.PopularWordHandler;
import org.codelibs.fess.plugin.webapp.api.v1.handler.ScrollSearchHandler;
import org.codelibs.fess.plugin.webapp.api.v1.handler.SearchHandler;
import org.codelibs.fess.plugin.webapp.api.v1.handler.SuggestHandler;
import org.codelibs.fess.app.service.AccessTokenService;
import org.codelibs.fess.exception.InvalidAccessTokenException;
import org.codelibs.fess.util.ComponentUtil;

import jakarta.annotation.PostConstruct;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Dispatcher API manager for the {@code /api/v1} endpoint family.
 * Delegates each request to the first matching {@link ApiHandler}.
 */
public class SearchApiManager extends BaseApiManager {

    private static final Logger logger = LogManager.getLogger(SearchApiManager.class);

    private static final String CHAT_PATH_PREFIX = "/api/v1/chat";

    private static final int SC_TOO_MANY_REQUESTS = 429;

    /**
     * Default MIME type used by the dispatcher's 404 fallback and propagated to handlers via
     * {@link #setMimeType(String)}.
     */
    protected String mimeType = "application/json";

    /**
     * Ordered list of handlers. FavoriteHandler precedes ScrollSearchHandler precedes SearchHandler
     * so that {@code /api/v1/documents/{id}/favorite} and {@code /api/v1/documents/all} win over the
     * generic search fallback. ChatStreamHandler precedes ChatHandler for the same reason on the
     * chat side.
     */
    private final List<ApiHandler> handlers;

    /**
     * Constructor. Initialises the handler chain in dispatch priority order.
     */
    public SearchApiManager() {
        setPathPrefix("/api/v1");
        handlers = List.of(new ChatStreamHandler(), new ChatHandler(), new FavoriteHandler(), new ScrollSearchHandler(),
                new FavoritesHandler(), new LabelHandler(), new PopularWordHandler(), new SuggestHandler(), new PingHandler(),
                new SearchHandler());
    }

    /**
     * Registers this API manager with the {@link org.codelibs.fess.api.WebApiManagerFactory}.
     */
    @PostConstruct
    public void register() {
        if (logger.isInfoEnabled()) {
            logger.info("Loaded {}", this.getClass().getSimpleName());
        }
        ComponentUtil.getWebApiManagerFactory().add(this);
    }

    @Override
    public boolean matches(final HttpServletRequest request) {
        final String servletPath = request.getServletPath();
        // Exact or sub-path only: startsWith would also match "/api/v1x", which the path-based filters of Fess, such as the
        // bot challenge, do not treat as this API.
        if (!servletPath.equals(pathPrefix) && !servletPath.startsWith(pathPrefix + "/")) {
            return false;
        }
        final FessConfig fessConfig = ComponentUtil.getFessConfig();
        // Always match chat paths when RAG is enabled, regardless of isWebApiJson
        if (servletPath.startsWith(CHAT_PATH_PREFIX) && fessConfig.isRagChatEnabled()) {
            return true;
        }
        return fessConfig.isWebApiJson();
    }

    @Override
    public void process(final HttpServletRequest request, final HttpServletResponse response, final FilterChain chain)
            throws IOException, ServletException {
        for (final ApiHandler handler : handlers) {
            if (handler.matches(request)) {
                final int refusal = getRefusalStatus(handler, request);
                if (refusal != 0) {
                    AbstractApiHandler.writeJsonResponse(refusal, AbstractApiHandler.escapeJsonKeyValue("message",
                            refusal == HttpServletResponse.SC_FORBIDDEN ? "The chat is not permitted for this user." : "Login required."),
                            mimeType);
                    return;
                }
                if (handler instanceof ChatHandler || handler instanceof ChatStreamHandler) {
                    serveChat(handler, request, response, chain);
                } else {
                    handler.handle(request, response, chain);
                }
                return;
            }
        }
        AbstractApiHandler.writeJsonResponse(HttpServletResponse.SC_NOT_FOUND,
                AbstractApiHandler.escapeJsonKeyValue("message", "Not found."), mimeType);
    }

    /**
     * Decides whether a matched request is refused before its handler runs.
     *
     * <p>The v2 API refuses an anonymous caller while {@code login.required} is on, and the chat to a user
     * outside {@code rag.chat.permissions}. This family answered both anonymously, so the same checks are
     * made here. Only the health check is served without a login. As in v2, a registered, unexpired access
     * token stands in for the login on the endpoints where the token decides what the caller sees: search,
     * scroll, suggest, labels and popular words. The favorites and the chat act for a signed-in user.</p>
     *
     * @param handler the handler the request matched
     * @param request the incoming request
     * @return 0 to serve the request, otherwise the status to refuse it with
     */
    protected int getRefusalStatus(final ApiHandler handler, final HttpServletRequest request) {
        if (handler instanceof PingHandler) {
            return 0;
        }
        final boolean chat = handler instanceof ChatHandler || handler instanceof ChatStreamHandler;
        final boolean loggedIn = isLoggedIn();
        if (chat && !isChatPermitted()) {
            return loggedIn ? HttpServletResponse.SC_FORBIDDEN : HttpServletResponse.SC_UNAUTHORIZED;
        }
        if (!isLoginRequired() || loggedIn) {
            return 0;
        }
        final boolean acceptsToken = !chat && !(handler instanceof FavoriteHandler) && !(handler instanceof FavoritesHandler);
        return acceptsToken && hasValidAccessToken(request) ? 0 : HttpServletResponse.SC_UNAUTHORIZED;
    }

    /**
     * Serves a chat request. As in the v2 API, an access token that is not registered or has expired is refused
     * before the model is called, one caller may send only {@code api.chat.rate.limit.per.user.per.minute}
     * requests in a minute, and has only {@code api.chat.max.concurrent.requests.per.user} requests running at
     * the same time. Both are counted together with those of {@code /api/v2/chat}.
     *
     * @param handler the chat handler the request matched
     * @param request the incoming request
     * @param response the response
     * @param chain the filter chain
     * @throws IOException if the response cannot be written
     * @throws ServletException if the handler fails
     */
    protected void serveChat(final ApiHandler handler, final HttpServletRequest request, final HttpServletResponse response,
            final FilterChain chain) throws IOException, ServletException {
        final String tokenError = getAccessTokenError(request);
        if (tokenError != null) {
            response.setHeader("WWW-Authenticate", "Bearer error=\"" + tokenError + "\"");
            writeRefusal(HttpServletResponse.SC_UNAUTHORIZED, "The access token is not available.");
            return;
        }
        final int perMinute = getChatRateLimitPerMinute();
        final int max = getMaxConcurrentChats();
        final String key = perMinute > 0 || max > 0 ? getChatRateLimitKey(request) : null;
        final boolean keyed = StringUtil.isNotBlank(key);
        if (keyed && perMinute > 0 && !allowChat(key, perMinute)) {
            response.setHeader("Retry-After", "60");
            writeRefusal(SC_TOO_MANY_REQUESTS, "Too many chat requests.");
            return;
        }
        final boolean counted = keyed && max > 0;
        if (counted && !enterChat(key, max)) {
            response.setHeader("Retry-After", "5");
            writeRefusal(SC_TOO_MANY_REQUESTS, "Too many concurrent chat requests.");
            return;
        }
        try {
            handler.handle(request, response, chain);
        } finally {
            if (counted) {
                leaveChat(key);
            }
        }
    }

    /**
     * Returns why the access token of the request cannot be used.
     *
     * @param request the incoming request
     * @return the error type, or null if the request has no token or a usable one
     */
    protected String getAccessTokenError(final HttpServletRequest request) {
        try {
            // a malformed Authorization header is refused while the token is read
            if (StringUtil.isNotBlank(ComponentUtil.getAccessTokenHelper().getAccessTokenFromRequest(request))) {
                ComponentUtil.getComponent(AccessTokenService.class).getTokenPermissions(request);
            }
            return null;
        } catch (final InvalidAccessTokenException e) {
            if (logger.isDebugEnabled()) {
                logger.debug("The access token was refused.", e);
            }
            return e.getType();
        }
    }

    /**
     * Returns the number of chat requests one caller may send in a minute.
     *
     * @return the limit, or 0 or less for none
     */
    protected int getChatRateLimitPerMinute() {
        return ComponentUtil.getFessConfig().getChatRateLimitPerMinute();
    }

    /**
     * Returns the number of chat requests one caller may have running.
     *
     * @return the limit, or 0 or less for none
     */
    protected int getMaxConcurrentChats() {
        return ComponentUtil.getFessConfig().getChatMaxConcurrentRequestsPerUser();
    }

    /**
     * Returns the key the chat requests of a caller are counted by.
     *
     * @param request the incoming request
     * @return the signed-in user, or the client address
     */
    protected String getChatRateLimitKey(final HttpServletRequest request) {
        return ComponentUtil.getChatApiHelper()
                .resolveChatRateLimitKey(ComponentUtil.getSystemHelper().getUsername(),
                        () -> ComponentUtil.getRateLimitHelper().getClientIp(request));
    }

    /**
     * Counts a chat request against the requests per minute of a caller.
     *
     * @param key the key of the caller
     * @param perMinute the number of requests allowed in a minute
     * @return false if the caller has used them up
     */
    protected boolean allowChat(final String key, final int perMinute) {
        return ComponentUtil.getLoginRateLimiter().allow(LoginRateLimiter.Scope.CHAT, key, perMinute, 60);
    }

    /**
     * Takes one of the chat slots of a caller.
     *
     * @param key the key of the caller
     * @param max the number of slots
     * @return false if all of them are taken
     */
    protected boolean enterChat(final String key, final int max) {
        return ComponentUtil.getLoginRateLimiter().tryEnter(LoginRateLimiter.Scope.CHAT, key, max);
    }

    /**
     * Gives back a slot taken by {@link #enterChat}.
     *
     * @param key the key of the caller
     */
    protected void leaveChat(final String key) {
        ComponentUtil.getLoginRateLimiter().leave(LoginRateLimiter.Scope.CHAT, key);
    }

    /**
     * Writes the response of a refused request.
     *
     * @param status the HTTP status
     * @param message the message
     */
    protected void writeRefusal(final int status, final String message) {
        AbstractApiHandler.writeJsonResponse(status, AbstractApiHandler.escapeJsonKeyValue("message", message), mimeType);
    }

    /**
     * Returns whether a user is logged in to the current session.
     *
     * @return true if one is
     */
    protected boolean isLoggedIn() {
        return ComponentUtil.getFessLoginAssist().getSavedUserBean().isPresent();
    }

    /**
     * Returns whether {@code login.required} is on.
     *
     * @return true if it is
     */
    protected boolean isLoginRequired() {
        return ComponentUtil.getFessConfig().isLoginRequired();
    }

    /**
     * Returns whether the current user may use the chat ({@code rag.chat.permissions}).
     *
     * @return true if the user may
     */
    protected boolean isChatPermitted() {
        return ComponentUtil.getChatApiHelper().isChatPermitted();
    }

    /**
     * Returns whether the request carries a registered, unexpired access token.
     *
     * @param request the incoming request
     * @return true if it does
     */
    protected boolean hasValidAccessToken(final HttpServletRequest request) {
        if (StringUtil.isBlank(ComponentUtil.getAccessTokenHelper().getAccessTokenFromRequest(request))) {
            return false;
        }
        try {
            return ComponentUtil.getComponent(AccessTokenService.class).getTokenPermissions(request).isPresent();
        } catch (final InvalidAccessTokenException e) {
            if (logger.isDebugEnabled()) {
                logger.debug("The access token was refused.", e);
            }
            return false;
        }
    }

    @Override
    protected void writeHeaders(final HttpServletResponse response) {
        ComponentUtil.getFessConfig().getApiJsonResponseHeaderList().forEach(e -> response.setHeader(e.getFirst(), e.getSecond()));
    }

    /**
     * Sets the response MIME type. Propagated to every handler so that operator overrides via DI
     * actually take effect.
     *
     * @param mimeType the MIME type string (without charset suffix)
     */
    public void setMimeType(final String mimeType) {
        this.mimeType = mimeType;
        for (final ApiHandler h : handlers) {
            if (h instanceof final AbstractApiHandler a) {
                a.setMimeType(mimeType);
            }
        }
    }
}
