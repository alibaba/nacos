/*
 * Copyright 1999-2026 Alibaba Group Holding Ltd.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.alibaba.nacos.airegistry.service.ard;

import com.alibaba.nacos.ai.constant.AiResourceConstants;
import com.alibaba.nacos.ai.constant.Constants;
import com.alibaba.nacos.ai.model.search.AiResourceSearchResult;
import com.alibaba.nacos.ai.service.agent.AgentArtifactBuilder;
import com.alibaba.nacos.ai.service.search.AiResourceSearchService;
import com.alibaba.nacos.ai.service.search.AiResourceSearchService.Aggregation;
import com.alibaba.nacos.ai.service.search.AiResourceSearchService.AggregationBucket;
import com.alibaba.nacos.ai.service.search.AiResourceSearchService.AggregationRequest;
import com.alibaba.nacos.ai.service.search.AiResourceSearchService.AggregationResult;
import com.alibaba.nacos.ai.service.search.AiResourceSearchService.Page;
import com.alibaba.nacos.ai.service.search.AiResourceSearchService.Predicate;
import com.alibaba.nacos.ai.service.search.AiResourceSearchService.PredicateOperator;
import com.alibaba.nacos.ai.service.search.AiResourceSearchService.Query;
import com.alibaba.nacos.ai.service.search.AiResourceSearchService.Sort;
import com.alibaba.nacos.api.exception.NacosException;
import com.alibaba.nacos.api.exception.api.NacosApiException;
import com.alibaba.nacos.api.model.v2.ErrorCode;
import com.alibaba.nacos.airegistry.config.ConditionalOnArdEnabled;
import com.alibaba.nacos.common.utils.StringUtils;
import com.alibaba.nacos.airegistry.constant.ArdProtocolConstants;
import com.alibaba.nacos.airegistry.model.ard.ArdCatalog;
import com.alibaba.nacos.airegistry.model.ard.ArdCatalogEntry;
import com.alibaba.nacos.airegistry.model.ard.ArdManifest;
import com.alibaba.nacos.airegistry.model.ard.ArdExploreRequest;
import com.alibaba.nacos.airegistry.model.ard.ArdExploreResponse;
import com.alibaba.nacos.airegistry.model.ard.ArdFacetRequest;
import com.alibaba.nacos.airegistry.model.ard.ArdHostInfo;
import com.alibaba.nacos.airegistry.model.ard.ArdListResponse;
import com.alibaba.nacos.airegistry.model.ard.ArdSearchQuery;
import com.alibaba.nacos.airegistry.model.ard.ArdSearchRequest;
import com.alibaba.nacos.airegistry.model.ard.ArdSearchResponse;
import com.alibaba.nacos.airegistry.model.ard.ArdSearchResult;
import com.alibaba.nacos.sys.env.EnvUtil;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Nacos Local ARD protocol adaptor backed by the AI resource search capability.
 *
 * @author nacos
 */
@Service
@ConditionalOnArdEnabled
public class ArdSearchServiceImpl implements ArdSearchService {
    
    private static final int DEFAULT_PAGE_SIZE = 10;
    
    private static final int MAX_PAGE_SIZE = 100;
    
    private static final int DEFAULT_LIST_PAGE_SIZE = 20;
    
    private static final int MAX_LIST_PAGE_SIZE = 100;
    
    private static final int DEFAULT_FACET_LIMIT = 20;
    
    private static final String KEY_CATALOG_BASE_URL = "nacos.ai.ard.catalog.base-url";
    
    private static final String KEY_CATALOG_HOST_DISPLAY_NAME =
        "nacos.ai.ard.catalog.host.display-name";
    
    private static final String KEY_CATALOG_HOST_DOCUMENTATION_URL =
        "nacos.ai.ard.catalog.host.documentation-url";
    
    private static final String KEY_REGISTRY_PUBLISHER = "nacos.ai.ard.registry.publisher";
    
    private static final String KEY_CATALOG_TRUST_IDENTITY =
        "nacos.ai.ard.catalog.trust.identity";
    
    private static final String KEY_CATALOG_TRUST_IDENTITY_TYPE =
        "nacos.ai.ard.catalog.trust.identity-type";
    
    private static final Pattern LEGACY_IDENTIFIER_PREFIX = Pattern.compile("[A-Za-z0-9.-]+");
    
    private static final String LIST_FIELD_PATH_REGEX =
        "[A-Za-z_][A-Za-z0-9_-]*(?:\\.[A-Za-z_][A-Za-z0-9_-]*)*";
    
    private static final Pattern FIELD_PATH = Pattern.compile("^[^.\\s]+(?:\\.[^.\\s]+)*$");
    
    private static final Pattern LIST_FILTER_EXPRESSION = Pattern.compile(
        "^\\s*(" + LIST_FIELD_PATH_REGEX + ")\\s*(=|>)\\s*'((?:\\\\.|[^'\\\\])*)'\\s*$");
    
    private static final String AGGREGATION_FACET_PREFIX = "facet:";
    
    private static final String AGGREGATION_TYPE_RESOURCE = "__ard_type_resource";
    
    private static final String AGGREGATION_TYPE_AGENT_PRIMARY = "__ard_type_agent_primary";
    
    private final AiResourceSearchService searchService;
    
    public ArdSearchServiceImpl(AiResourceSearchService searchService) {
        this.searchService = searchService;
    }
    
    @Override
    public ArdSearchResponse search(ArdSearchRequest request) throws NacosException {
        SearchContext context = validateAndBuildContext(request);
        ArdPageToken token = token(context);
        context.pageToken = token.decode(context.pageToken);
        if (!matchesProtocolFilters(context)) {
            ArdSearchResponse response = searchResponse(Collections.emptyList(), null);
            response.setEnhancementStatus(
                searchService.isRelevanceFilteringEnabled() ? "bypassed" : "disabled");
            return response;
        }
        AiResourceSearchService.Query query = toSearchQuery(context);
        query.setRelevanceRequested(true);
        Page page = searchService.search(query);
        List<ArdSearchResult> results = new ArrayList<>();
        for (AiResourceSearchResult item : page.getItems()) {
            ArdSearchResult result = toResult(item, context.kinds);
            result.setScore(item.getScore());
            results.add(result);
        }
        ArdSearchResponse response = searchResponse(results, token.encode(page.getNextCursor()));
        response.setEnhancementStatus(page.getEnhancementStatus());
        return response;
    }
    
    @Override
    public ArdExploreResponse explore(ArdExploreRequest request) throws NacosException {
        ExploreContext context = validateAndBuildExploreContext(request);
        AggregationResult result = matchesProtocolFilters(context)
            ? searchService.aggregate(toSearchQuery(context),
                aggregationRequests(context.facets))
            : new AggregationResult(0, Collections.emptyMap());
        ArdExploreResponse response = new ArdExploreResponse();
        Map<String, ArdExploreResponse.FacetResult> facets = new LinkedHashMap<>();
        for (ResolvedFacet resolved : context.facets) {
            facets.put(resolved.original(),
                facet(result, resolved.request(), resolved.original(), context.kinds));
        }
        response.setFacets(facets);
        return response;
    }
    
    @Override
    public ArdListResponse list(String namespaceId, String filter, String orderBy,
        Integer pageSize, String pageToken) throws NacosException {
        ListContext context = validateAndBuildListContext(namespaceId, filter, orderBy, pageSize,
            pageToken);
        ArdPageToken token = token(context);
        context.pageToken = token.decode(context.pageToken);
        if (!matchesProtocolFilters(context)) {
            return listResponse(Collections.emptyList(), null, 0);
        }
        Page page = searchService.list(toSearchQuery(context));
        List<ArdCatalogEntry> results = new ArrayList<>();
        for (AiResourceSearchResult item : page.getItems()) {
            results.add(toCatalogEntry(item, context.kinds));
        }
        return listResponse(results, token.encode(page.getNextCursor()), page.getTotalMatched());
    }
    
    private ArdPageToken token(SearchContext context) {
        Map<String, Object> conditions = new LinkedHashMap<>();
        conditions.put("text", context.text);
        conditions.put("filter",
            context.filter.stream()
                .map(filter -> List.of(filter.field(),
                    filter.values().stream().distinct().sorted().toList()))
                .sorted(java.util.Comparator.comparing(Object::toString)).toList());
        if (context instanceof ListContext list) {
            conditions.put("order", list.orderBy);
            conditions.put("descending", list.orderDescending);
            conditions.put("createdAfter", String.valueOf(list.createdAfter));
            conditions.put("updatedAfter", String.valueOf(list.updatedAfter));
        }
        return ArdPageToken.of(context instanceof ListContext ? "list" : "search",
            context.namespaceId, conditions);
    }
    
    @Override
    public ArdCatalog catalog(String namespaceId) throws NacosException {
        String resolvedNamespace = normalizeNamespaceId(namespaceId);
        ArdCatalog catalog = new ArdCatalog();
        catalog.setSpecVersion(ArdProtocolConstants.LEGACY_CATALOG_SPEC_VERSION);
        catalog.setHost(hostInfo());
        List<ArdCatalogEntry> entries = new ArrayList<>();
        entries.add(registryEntry());
        Query query = new Query();
        query.setNamespaceId(resolvedNamespace);
        query.setResourceTypes(allResourceTypes());
        query.setLimit(MAX_LIST_PAGE_SIZE);
        String pageToken = null;
        do {
            query.setCursor(pageToken);
            Page page = searchService.list(query);
            for (AiResourceSearchResult item : page.getItems()) {
                ArdCatalogEntry legacy = toCatalogEntry(item, Arrays.asList(ResourceKind.values()));
                Map<String, Object> metadata = protocolMetadata(item.getMetadata());
                if (item.getGmtCreate() != null) {
                    metadata.put("createdAt", formatTimestamp(item.getGmtCreate()));
                }
                legacy.setMetadata(metadata);
                entries.add(legacy);
            }
            pageToken = page.getNextCursor();
        } while (StringUtils.isNotBlank(pageToken));
        catalog.setEntries(entries);
        return catalog;
    }
    
    private Query toSearchQuery(SearchContext context) {
        Query query = new Query();
        query.setNamespaceId(context.namespaceId);
        String prefix = "urn:air:" + legacyIdentifierPrefix() + ":";
        query.setResourceKey(
            (namespace, type, name) -> resourceIdentifier(prefix, namespace, type, name));
        for (ArdQueryMapper.Filter filter : context.filter) {
            registerField(query, filter.path(), context.kinds);
        }
        if (context instanceof ExploreContext explore) {
            query.setRelevanceRequested(StringUtils.isNotBlank(context.text));
            for (ResolvedFacet facet : explore.facets) {
                registerField(query, facet.path(), context.kinds);
            }
        }
        query.setText(context.text);
        query.setResourceTypes(context.resourceTypes);
        query.setPredicates(domainPredicates(context));
        query.setCursor(context.pageToken);
        query.setLimit(context.pageSize);
        if (context instanceof ListContext) {
            ListContext listContext = (ListContext) context;
            query.setDescending(listContext.orderDescending);
            query.setCreatedAfter(listContext.createdAfter);
            query.setUpdatedAfter(listContext.updatedAfter);
            if ("displayName".equals(listContext.orderBy)) {
                query.setSort(Sort.DISPLAY_NAME);
            } else if ("identifier".equals(listContext.orderBy)) {
                query.setSort(Sort.RESOURCE_KEY);
            }
        }
        return query;
    }
    
    private void registerField(Query query, ArdFilterPath path, List<ResourceKind> kinds) {
        String field = path.field();
        if ("type".equals(field) || "version".equals(field) || "source".equals(field)) {
            return;
        }
        query.addField(field, item -> {
            Object value = switch (path.root()) {
                case "metadata" -> ArdPublicFieldPolicy.metadata(item);
                case "description" -> item.getDescription();
                case "displayName" -> item.getDisplayName();
                case "tags" -> item.getTags();
                case "capabilities" -> item.getCapabilities();
                case "representativeQueries" ->
                    ArdEntryRenderer.legacyQueries(item.getRepresentativeQueries());
                case "updatedAt" -> formatTimestamp(item.getGmtModified());
                case "identifier" -> buildIdentifier(item);
                case "publisher" -> ArdIdentifierCodec.publisher(buildIdentifier(item));
                case "url" -> withBaseUrl(buildResourceUrl(item, selectKind(item, kinds)));
                default -> null;
            };
            return ArdPublicFieldPolicy.values(path, value);
        });
    }
    
    private List<Predicate> domainPredicates(SearchContext context) {
        List<Predicate> result = new ArrayList<>();
        for (ArdQueryMapper.Filter filter : context.filter) {
            String key = filter.field();
            if ("version".equals(key)) {
                key = "resourceVersion";
            } else if ("type".equals(key) || "source".equals(key)) {
                continue;
            }
            PredicateOperator operator =
                "displayName".equals(key) && filter.path().selectors() == null
                    ? PredicateOperator.LITERAL_CONTAINS : PredicateOperator.EXACT_ANY;
            result.add(new Predicate(key, operator, filter.values(),
                filter.path().selectors() != null || "resourceVersion".equals(key)
                    || "identifier".equals(key)));
        }
        if (context.filter.stream().anyMatch(filter -> "type".equals(filter.field()))) {
            List<String> artifactKinds = new ArrayList<>();
            for (ResourceKind kind : context.kinds) {
                if (kind.artifactKind != null) {
                    artifactKinds.add(kind.artifactKind);
                }
            }
            if (!artifactKinds.isEmpty()) {
                // Select the representation before deriving its URL for a path predicate.
                result.add(0, new Predicate("metadata.artifactKinds", PredicateOperator.EXACT_ANY,
                    artifactKinds, false,
                    Collections.singletonList(Constants.Agent.RESOURCE_TYPE_AGENT)));
            }
        }
        return result;
    }
    
    private boolean matchesProtocolFilters(SearchContext context) {
        if (context.kinds.isEmpty()) {
            return false;
        }
        for (ArdQueryMapper.Filter filter : context.filter) {
            String field = filter.field();
            if ("source".equals(field) && !matchesConstantFilter(filter.values(), sourceUri())) {
                return false;
            }
        }
        return true;
    }
    
    private boolean matchesConstantFilter(List<String> expected, String actual) {
        return expected == null || expected.isEmpty()
            || equalsIgnoreCase(expected, actual);
    }
    
    private String property(String key, String defaultValue) {
        String value = System.getProperty(key);
        if (StringUtils.isNotBlank(value)) {
            return value;
        }
        try {
            return EnvUtil.getProperty(key, defaultValue);
        } catch (Exception ignored) {
            return defaultValue;
        }
    }
    
    private SearchContext validateAndBuildContext(ArdSearchRequest request)
        throws NacosApiException {
        if (request == null || request.getQuery() == null
            || StringUtils.isBlank(request.getQuery().getText())) {
            throw new NacosApiException(NacosException.INVALID_PARAM,
                ErrorCode.PARAMETER_MISSING, "Required parameter `query.text` not present");
        }
        String federation = StringUtils.isBlank(request.getFederation())
            ? ArdProtocolConstants.FEDERATION_AUTO : request.getFederation().trim();
        if (!Arrays.asList(ArdProtocolConstants.FEDERATION_AUTO,
            ArdProtocolConstants.FEDERATION_REFERRALS,
            ArdProtocolConstants.FEDERATION_NONE).contains(federation)) {
            throw new NacosApiException(NacosException.INVALID_PARAM,
                ErrorCode.PARAMETER_VALIDATE_ERROR,
                "Unsupported ARD federation mode: " + federation);
        }
        ArdSearchQuery query = request.getQuery();
        List<ArdQueryMapper.Filter> filter;
        try {
            filter = new ArdQueryMapper().map(query);
        } catch (IllegalArgumentException e) {
            throw new NacosApiException(NacosException.INVALID_PARAM,
                ErrorCode.PARAMETER_VALIDATE_ERROR,
                e, e.getMessage());
        }
        SearchContext context = new SearchContext();
        context.namespaceId = StringUtils.isBlank(request.getNamespaceId())
            ? com.alibaba.nacos.api.common.Constants.DEFAULT_NAMESPACE_ID
            : request.getNamespaceId();
        context.text = query.getText().trim();
        context.filter = filter;
        context.pageSize = normalizePageSize(request.getPageSize());
        context.pageToken = request.getPageToken();
        context.kinds = resolveKinds(filter);
        context.resourceTypes = resourceTypes(context.kinds);
        return context;
    }
    
    private ExploreContext validateAndBuildExploreContext(ArdExploreRequest request)
        throws NacosApiException {
        if (request == null || request.getResultType() == null
            || request.getResultType().getFacets() == null
            || request.getResultType().getFacets().isEmpty()) {
            throw new NacosApiException(NacosException.INVALID_PARAM,
                ErrorCode.PARAMETER_MISSING,
                "Required parameter `resultType.facets` not present");
        }
        ArdSearchQuery query = request.getQuery() == null ? new ArdSearchQuery()
            : request.getQuery();
        ArdQueryMapper mapper = new ArdQueryMapper();
        ExploreContext context = new ExploreContext();
        try {
            ArdTermPathResolver resolver = mapper.resolver(query);
            context.filter = mapper.map(query, resolver);
            context.facets = normalizeFacets(request.getResultType().getFacets(), resolver);
        } catch (IllegalArgumentException e) {
            throw new NacosApiException(NacosException.INVALID_PARAM,
                ErrorCode.PARAMETER_VALIDATE_ERROR,
                e, e.getMessage());
        }
        context.namespaceId = normalizeNamespaceId(request.getNamespaceId());
        context.text = StringUtils.isBlank(query.getText()) ? null : query.getText().trim();
        context.pageToken = null;
        context.kinds = resolveKinds(context.filter);
        context.resourceTypes = resourceTypes(context.kinds);
        return context;
    }
    
    private ListContext validateAndBuildListContext(String namespaceId, String filter,
        String orderBy, Integer pageSize, String pageToken) throws NacosApiException {
        ListContext context = new ListContext();
        context.namespaceId = normalizeNamespaceId(namespaceId);
        Map<String, List<String>> normalized = normalizeListFilter(filter, context);
        validateFilterKeys(normalized.keySet());
        try {
            context.filter = ArdQueryMapper.legacy(normalized);
        } catch (IllegalArgumentException e) {
            throw new NacosApiException(NacosException.INVALID_PARAM,
                ErrorCode.PARAMETER_VALIDATE_ERROR, e, e.getMessage());
        }
        context.kinds = resolveKinds(context.filter);
        context.resourceTypes = resourceTypes(context.kinds);
        context.pageSize = normalizeListPageSize(pageSize);
        context.pageToken = pageToken;
        parseOrderBy(orderBy, context);
        return context;
    }
    
    private String normalizeNamespaceId(String namespaceId) {
        return StringUtils.isBlank(namespaceId)
            ? com.alibaba.nacos.api.common.Constants.DEFAULT_NAMESPACE_ID : namespaceId;
    }
    
    private List<ResolvedFacet> normalizeFacets(List<ArdFacetRequest> facets,
        ArdTermPathResolver resolver) throws NacosApiException {
        Map<String, ResolvedFacet> result = new LinkedHashMap<>();
        for (ArdFacetRequest facet : facets) {
            if (facet == null || StringUtils.isBlank(facet.getField())) {
                throw new NacosApiException(NacosException.INVALID_PARAM,
                    ErrorCode.PARAMETER_MISSING,
                    "Required parameter `resultType.facets.field` not present");
            }
            String field = facet.getField().trim();
            ArdFacetRequest normalized = new ArdFacetRequest();
            ArdFilterPath path = resolver.resolve(field);
            normalized.setField(path.field());
            normalized.setLimit(facetLimit(facet.getLimit()));
            normalized.setMinCount(facet.getMinCount() == null ? 1
                : Math.max(1, facet.getMinCount()));
            result.put(field, new ResolvedFacet(field, normalized, path));
        }
        return List.copyOf(result.values());
    }
    
    private int facetLimit(Integer limit) {
        if (limit == null || limit <= 0) {
            return DEFAULT_FACET_LIMIT;
        }
        return Math.min(limit, MAX_LIST_PAGE_SIZE);
    }
    
    private Map<String, List<String>> normalizeListFilter(String filter,
        ListContext context) throws NacosApiException {
        Map<String, List<String>> result = new LinkedHashMap<>();
        if (StringUtils.isBlank(filter)) {
            return result;
        }
        for (String expression : splitListFilter(filter)) {
            Matcher matcher = LIST_FILTER_EXPRESSION.matcher(expression);
            if (!matcher.matches()) {
                throw new NacosApiException(NacosException.INVALID_PARAM,
                    ErrorCode.PARAMETER_VALIDATE_ERROR,
                    "Invalid ARD list filter expression: " + expression);
            }
            String field = matcher.group(1);
            String operator = matcher.group(2);
            String value = unescapeFilterValue(expression, matcher.group(3));
            if ("createdAfter".equals(field) || "updatedAfter".equals(field)) {
                if (!">".equals(operator)) {
                    throw invalidFilterOperator(field, operator);
                }
                Instant instant = parseInstant(field, value);
                if ("createdAfter".equals(field)) {
                    context.createdAfter = instant;
                } else {
                    context.updatedAfter = instant;
                }
                continue;
            }
            if (!"=".equals(operator)) {
                throw invalidFilterOperator(field, operator);
            }
            addFilter(result, field, commaSeparatedValues(field, value));
        }
        return result;
    }
    
    private List<String> splitListFilter(String filter) throws NacosApiException {
        List<String> result = new ArrayList<>();
        int start = 0;
        boolean quoted = false;
        boolean escaped = false;
        for (int i = 0; i < filter.length(); i++) {
            char current = filter.charAt(i);
            if (escaped) {
                escaped = false;
                continue;
            }
            if (quoted && current == '\\') {
                escaped = true;
                continue;
            }
            if (current == '\'') {
                quoted = !quoted;
                continue;
            }
            if (!quoted && isAndSeparator(filter, i)) {
                addFilterExpression(result, filter.substring(start, i));
                i += 2;
                start = i + 1;
            }
        }
        if (quoted || escaped) {
            throw new NacosApiException(NacosException.INVALID_PARAM,
                ErrorCode.PARAMETER_VALIDATE_ERROR, "Unterminated ARD list filter value");
        }
        addFilterExpression(result, filter.substring(start));
        return result;
    }
    
    private boolean isAndSeparator(String filter, int index) {
        return index > 0 && index + 3 < filter.length()
            && filter.regionMatches(true, index, "AND", 0, 3)
            && Character.isWhitespace(filter.charAt(index - 1))
            && Character.isWhitespace(filter.charAt(index + 3));
    }
    
    private void addFilterExpression(List<String> expressions, String expression)
        throws NacosApiException {
        if (StringUtils.isBlank(expression)) {
            throw new NacosApiException(NacosException.INVALID_PARAM,
                ErrorCode.PARAMETER_VALIDATE_ERROR, "ARD list filter expression is blank");
        }
        expressions.add(expression.trim());
    }
    
    private String unescapeFilterValue(String expression, String value)
        throws NacosApiException {
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < value.length(); i++) {
            char current = value.charAt(i);
            if (current != '\\') {
                result.append(current);
                continue;
            }
            if (++i >= value.length()) {
                throw invalidFilterEscape(expression);
            }
            char escaped = value.charAt(i);
            if (escaped != '\\' && escaped != '\'') {
                throw invalidFilterEscape(expression);
            }
            result.append(escaped);
        }
        return result.toString();
    }
    
    private NacosApiException invalidFilterOperator(String field, String operator) {
        return new NacosApiException(NacosException.INVALID_PARAM,
            ErrorCode.PARAMETER_VALIDATE_ERROR,
            "Unsupported ARD list filter operator `" + operator + "` for `" + field + "`");
    }
    
    private NacosApiException invalidFilterEscape(String expression) {
        return new NacosApiException(NacosException.INVALID_PARAM,
            ErrorCode.PARAMETER_VALIDATE_ERROR,
            "Invalid escape in ARD list filter expression: " + expression);
    }
    
    private List<String> commaSeparatedValues(String field, String value)
        throws NacosApiException {
        if (StringUtils.isBlank(value)) {
            throw new NacosApiException(NacosException.INVALID_PARAM,
                ErrorCode.PARAMETER_VALIDATE_ERROR,
                "ARD list filter `" + field + "` should not be blank");
        }
        List<String> values = new ArrayList<>();
        for (String item : value.split(",")) {
            if (StringUtils.isNotBlank(item)) {
                values.add(item.trim());
            }
        }
        return values;
    }
    
    private Instant parseInstant(String field, String value) throws NacosApiException {
        try {
            return Instant.parse(value);
        } catch (DateTimeParseException ignored) {
            try {
                return LocalDate.parse(value).atStartOfDay(ZoneOffset.UTC).toInstant();
            } catch (DateTimeParseException e) {
                throw new NacosApiException(NacosException.INVALID_PARAM,
                    ErrorCode.PARAMETER_VALIDATE_ERROR, e,
                    "ARD list filter `" + field + "` should be ISO-8601 date or timestamp");
            }
        }
    }
    
    private int normalizeListPageSize(Integer pageSize) {
        if (pageSize == null || pageSize <= 0) {
            return DEFAULT_LIST_PAGE_SIZE;
        }
        return Math.min(pageSize, MAX_LIST_PAGE_SIZE);
    }
    
    private void parseOrderBy(String orderBy, ListContext context) throws NacosApiException {
        context.orderBy = "updatedAt";
        context.orderDescending = true;
        if (StringUtils.isBlank(orderBy)) {
            return;
        }
        String[] parts = orderBy.trim().split("\\s+");
        String field = parts[0];
        if ("name".equalsIgnoreCase(field)) {
            field = "displayName";
        } else if ("updated_at".equalsIgnoreCase(field)) {
            field = "updatedAt";
        }
        if (!"displayName".equals(field) && !"updatedAt".equals(field)
            && !"identifier".equals(field)) {
            throw new NacosApiException(NacosException.INVALID_PARAM,
                ErrorCode.PARAMETER_VALIDATE_ERROR, "Unsupported ARD orderBy field: " + field);
        }
        context.orderBy = field;
        context.orderDescending = parts.length > 1 && "desc".equalsIgnoreCase(parts[1]);
    }
    
    private void addFilter(Map<String, List<String>> result, String fieldPath,
        List<String> values) {
        result.computeIfAbsent(fieldPath, key -> new ArrayList<>()).addAll(values);
    }
    
    private void validateFilterKeys(Set<String> keys) throws NacosApiException {
        for (String key : keys) {
            if (StringUtils.isBlank(key) || !FIELD_PATH.matcher(key).matches()) {
                throw new NacosApiException(NacosException.INVALID_PARAM,
                    ErrorCode.PARAMETER_VALIDATE_ERROR,
                    "Invalid ARD field path: " + key);
            }
        }
    }
    
    private int normalizePageSize(Integer pageSize) {
        if (pageSize == null || pageSize <= 0) {
            return DEFAULT_PAGE_SIZE;
        }
        return Math.min(pageSize, MAX_PAGE_SIZE);
    }
    
    private List<ResourceKind> resolveKinds(List<ArdQueryMapper.Filter> filters) {
        List<ResourceKind> result = new ArrayList<>();
        for (ResourceKind kind : ResourceKind.values()) {
            boolean matches = true;
            for (ArdQueryMapper.Filter filter : filters) {
                if (("type".equals(filter.field())
                    && !equalsIgnoreCase(filter.values(), kind.mediaType))
                    || ("metadata".equals(filter.path().root())
                        && List.of("resourceType").equals(filter.path().selectors())
                        && !equalsIgnoreCase(filter.values(), kind.resourceType))) {
                    matches = false;
                    break;
                }
            }
            if (matches) {
                result.add(kind);
            }
        }
        return result;
    }
    
    private List<String> resourceTypes(List<ResourceKind> kinds) {
        Set<String> result = new LinkedHashSet<>();
        for (ResourceKind kind : kinds) {
            result.add(kind.resourceType);
        }
        return new ArrayList<>(result);
    }
    
    private ArdCatalogEntry toCatalogEntry(AiResourceSearchResult entry,
        List<ResourceKind> allowedKinds) {
        ArdCatalogEntry result = new ArdCatalogEntry();
        populateCatalogEntry(result, entry, selectKind(entry, allowedKinds));
        return result;
    }
    
    private ArdSearchResult toResult(AiResourceSearchResult entry,
        List<ResourceKind> allowedKinds) {
        ArdSearchResult result = new ArdSearchResult();
        populateCatalogEntry(result, entry, selectKind(entry, allowedKinds));
        result.setSource(sourceUri());
        return result;
    }
    
    private void populateCatalogEntry(ArdCatalogEntry result, AiResourceSearchResult entry,
        ResourceKind kind) {
        result.setIdentifier(buildIdentifier(entry));
        result.setDisplayName(entry.getDisplayName());
        result.setType(kind.mediaType);
        result.setUrl(withBaseUrl(buildResourceUrl(entry, kind)));
        result.setDescription(entry.getDescription());
        result.setTags(entry.getTags());
        result.setCapabilities(entry.getCapabilities());
        result.setRepresentativeQueries(
            ArdEntryRenderer.legacyQueries(entry.getRepresentativeQueries()));
        result.setVersion(entry.getResourceVersion());
        result.setUpdatedAt(formatTimestamp(entry.getGmtModified()));
        result.setMetadata(ArdPublicFieldPolicy.metadata(entry));
    }
    
    private ArdHostInfo hostInfo() {
        ArdHostInfo host = new ArdHostInfo();
        host.setDisplayName(property(KEY_CATALOG_HOST_DISPLAY_NAME, "Nacos AI Registry"));
        String identifier = StringUtils.isBlank(property(KEY_REGISTRY_PUBLISHER, ""))
            ? catalogHostIdentifier() : registryPublisherIdentifier();
        if (StringUtils.isNotBlank(identifier)) {
            host.setIdentifier(identifier);
        }
        String documentationUrl = property(KEY_CATALOG_HOST_DOCUMENTATION_URL, "");
        if (StringUtils.isNotBlank(documentationUrl)) {
            host.setDocumentationUrl(documentationUrl);
        }
        host.setTrustManifest(registryTrustManifest());
        return host;
    }
    
    @Override
    public ArdManifest hostManifest() {
        ArdCatalogEntry entry = registryEntry();
        if (StringUtils.isBlank(property(KEY_REGISTRY_PUBLISHER, ""))) {
            entry.setIdentifier("urn:nacos:ard:"
                + ArdIdentifierCodec.encode(catalogHostIdentifier()) + ":registry");
        }
        if (entry.getTrustManifest() != null) {
            entry.setTrustManifests(
                List.of(Map.of("contributor", entry.getTrustManifest().get("identity"))));
            entry.setTrustManifest(null);
        }
        entry.setRepresentativeQueries(List.of(
            "Find agents, skills, prompts and MCP servers for a task",
            "Find AI resources by capability, type and tags"));
        ArdManifest manifest = new ArdManifest();
        manifest.setEntries(List.of(ArdEntryRenderer.manifestEntry(entry)));
        ArdEntryRenderer.validateEntries(manifest.getEntries());
        ArdRfc8785Validator.validate(manifest);
        return manifest;
    }
    
    private ArdCatalogEntry registryEntry() {
        ArdCatalogEntry result = new ArdCatalogEntry();
        populateRegistryEntry(result);
        return result;
    }
    
    private void populateRegistryEntry(ArdCatalogEntry result) {
        result.setIdentifier("urn:air:" + registryPublisherIdentifier() + ":registry:nacos");
        result.setDisplayName(property(KEY_CATALOG_HOST_DISPLAY_NAME, "Nacos AI Registry"));
        result.setType(ArdProtocolConstants.MEDIA_TYPE_REGISTRY);
        result.setUrl(withBaseUrl(ArdProtocolConstants.CLIENT_PATH));
        result.setDescription("Nacos local AI Registry ARD search endpoint.");
        result.setTags(List.of("registry", "search", "dynamic"));
        result.setCapabilities(List.of("search", "explore", "list"));
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("searchEndpoint", endpoints().get("search"));
        metadata.put("exploreEndpoint", endpoints().get("explore"));
        metadata.put("listEndpoint", endpoints().get("agents"));
        metadata.put("artifactEndpoint", endpoints().get("artifacts"));
        metadata.put("resourceTypes", "agent,skill,prompt,mcp");
        result.setMetadata(metadata);
        result.setTrustManifest(registryTrustManifest());
    }
    
    private Map<String, String> endpoints() {
        Map<String, String> endpoints = new LinkedHashMap<>();
        endpoints.put("search", withBaseUrl(ArdProtocolConstants.CLIENT_PATH + "/search"));
        endpoints.put("explore", withBaseUrl(ArdProtocolConstants.CLIENT_PATH + "/explore"));
        endpoints.put("agents", withBaseUrl(ArdProtocolConstants.CLIENT_PATH + "/agents"));
        endpoints.put("artifacts", withBaseUrl(ArdProtocolConstants.CLIENT_PATH + "/artifacts"));
        return endpoints;
    }
    
    private String withBaseUrl(String url) {
        if (StringUtils.isBlank(url) || url.startsWith("http://") || url.startsWith("https://")) {
            return url;
        }
        String baseUrl = configuredBaseUrl();
        if (StringUtils.isBlank(baseUrl)) {
            baseUrl = currentRequestBaseUrl();
        }
        if (StringUtils.isBlank(baseUrl)) {
            return url;
        }
        String base = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1)
            : baseUrl;
        return url.startsWith("/") ? base + url : base + "/" + url;
    }
    
    private String configuredBaseUrl() {
        String baseUrl = property(KEY_CATALOG_BASE_URL, "");
        if (StringUtils.isBlank(baseUrl)) {
            return "";
        }
        return baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1)
            : baseUrl;
    }
    
    private String currentRequestBaseUrl() {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        if (!(attributes instanceof ServletRequestAttributes)) {
            return "";
        }
        HttpServletRequest request = ((ServletRequestAttributes) attributes).getRequest();
        return ServletUriComponentsBuilder.fromRequestUri(request)
            .replacePath(request.getContextPath())
            .replaceQuery(null)
            .build()
            .toUriString();
    }
    
    private String buildIdentifier(AiResourceSearchResult entry) {
        if (StringUtils.isBlank(entry.getNamespaceId())
            || StringUtils.isBlank(entry.getResourceType())
            || StringUtils.isBlank(entry.getResourceName())) {
            return null;
        }
        return resourceIdentifier("urn:air:" + legacyIdentifierPrefix() + ":",
            entry.getNamespaceId(),
            entry.getResourceType(), entry.getResourceName());
    }
    
    private String resourceIdentifier(String prefix, String namespace, String type, String name) {
        return prefix + ArdIdentifierCodec.encode(namespace) + ":" + ArdIdentifierCodec.encode(type)
            + ":" + ArdIdentifierCodec.encode(name);
    }
    
    private String buildResourceUrl(AiResourceSearchResult entry, ResourceKind kind) {
        StringBuilder url = new StringBuilder(ArdProtocolConstants.CLIENT_PATH)
            .append("/artifacts?namespaceId=").append(encode(entry.getNamespaceId()))
            .append("&resourceType=").append(encode(entry.getResourceType()))
            .append("&resourceName=").append(encode(entry.getResourceName()))
            .append("&version=").append(encode(entry.getResourceVersion()));
        if (ResourceKind.MCP == kind) {
            String mcpName = stringValue(entry.getMetadata().get("mcpName"));
            if (StringUtils.isNotBlank(mcpName)) {
                url.append("&mcpName=").append(encode(mcpName));
            }
        }
        if (kind.artifactKind != null) {
            url.append("&contentDigest=").append(
                encode(stringValue(entry.getMetadata().get("contentDigest"))));
            url.append("&representation=").append(encode(kind.artifactKind));
        }
        return url.toString();
    }
    
    private Map<String, Object> registryTrustManifest() {
        String identity = property(KEY_CATALOG_TRUST_IDENTITY, "");
        if (StringUtils.isBlank(identity)) {
            return null;
        }
        if (StringUtils.isBlank(property(KEY_REGISTRY_PUBLISHER, ""))) {
            throw new IllegalStateException("ARD Registry trust requires an explicit publisher");
        }
        ArdTrustIdentityValidator.validate(registryPublisherIdentifier(), identity);
        Map<String, Object> trustManifest = new LinkedHashMap<>();
        trustManifest.put("identity", identity);
        String identityType = property(KEY_CATALOG_TRUST_IDENTITY_TYPE, "");
        if (Arrays.asList("spiffe", "did", "https", "other").contains(identityType)) {
            trustManifest.put("identityType", identityType);
        }
        return trustManifest;
    }
    
    private String sourceUri() {
        return withBaseUrl(ArdProtocolConstants.CLIENT_PATH);
    }
    
    private Map<String, Object> protocolMetadata(Map<String, Object> metadata) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : metadata.entrySet()) {
            Object value = entry.getValue();
            if (value == null || value instanceof String || value instanceof Number
                || value instanceof Boolean) {
                result.put(entry.getKey(), value);
            }
        }
        return result;
    }
    
    private ResourceKind selectKind(AiResourceSearchResult entry,
        List<ResourceKind> allowedKinds) {
        if (!Constants.Agent.RESOURCE_TYPE_AGENT.equals(entry.getResourceType())) {
            return resourceKind(entry.getResourceType());
        }
        List<String> availableKinds = metadataValues(entry.getMetadata().get("artifactKinds"));
        String primaryArtifactKind = primaryArtifactKind(entry, availableKinds);
        ResourceKind primary = findAgentKind(primaryArtifactKind, allowedKinds, availableKinds);
        if (primary != null) {
            return primary;
        }
        for (ResourceKind kind : allowedKinds) {
            if (kind.artifactKind != null && availableKinds.contains(kind.artifactKind)) {
                return kind;
            }
        }
        throw new IllegalStateException("Agent has no selected ARD artifact representation: "
            + entry.getResourceName());
    }
    
    private String primaryArtifactKind(AiResourceSearchResult entry,
        List<String> availableKinds) {
        String primary = stringValue(entry.getMetadata().get("primaryArtifactKind"));
        if (StringUtils.isNotBlank(primary)) {
            return primary;
        }
        List<String> latestProtocols = metadataValues(
            entry.getMetadata().get("latestProtocols"));
        if (latestProtocols.size() == 1 && "a2a".equalsIgnoreCase(latestProtocols.get(0))
            && availableKinds.contains(AgentArtifactBuilder.ARTIFACT_KIND_A2A_AGENT_CARD)) {
            return AgentArtifactBuilder.ARTIFACT_KIND_A2A_AGENT_CARD;
        }
        return AgentArtifactBuilder.ARTIFACT_KIND_NACOS_AGENT;
    }
    
    private ResourceKind findAgentKind(String artifactKind, List<ResourceKind> allowedKinds,
        List<String> availableKinds) {
        if (!availableKinds.contains(artifactKind)) {
            return null;
        }
        for (ResourceKind kind : allowedKinds) {
            if (artifactKind.equals(kind.artifactKind)) {
                return kind;
            }
        }
        return null;
    }
    
    private List<String> metadataValues(Object value) {
        if (value instanceof Collection) {
            List<String> result = new ArrayList<>();
            for (Object each : (Collection<?>) value) {
                if (each != null) {
                    result.add(String.valueOf(each));
                }
            }
            return result;
        }
        return value == null ? Collections.emptyList()
            : Collections.singletonList(String.valueOf(value));
    }
    
    private ResourceKind resourceKind(String resourceType) {
        for (ResourceKind kind : ResourceKind.values()) {
            if (kind.resourceType.equals(resourceType) && kind.artifactKind == null) {
                return kind;
            }
        }
        throw new IllegalStateException("Unsupported ARD indexed resource type: " + resourceType);
    }
    
    private String encode(String value) {
        return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
    }
    
    private String catalogHostIdentifier() {
        return property(ArdProtocolConstants.KEY_CATALOG_HOST_IDENTIFIER,
            ArdProtocolConstants.DEFAULT_CATALOG_HOST_IDENTIFIER);
    }
    
    private String registryPublisherIdentifier() {
        String publisher = property(KEY_REGISTRY_PUBLISHER, "");
        return StringUtils.isBlank(publisher) ? legacyIdentifierPrefix()
            : ArdTrustIdentityValidator.normalizePublisher(publisher);
    }
    
    private String legacyIdentifierPrefix() {
        String identifier = catalogHostIdentifier();
        return LEGACY_IDENTIFIER_PREFIX.matcher(identifier).matches()
            ? identifier : encodePublisherIdentifier(identifier);
    }
    
    private String encodePublisherIdentifier(String value) {
        return "n1-" + Base64.getUrlEncoder().withoutPadding()
            .encodeToString(value.getBytes(StandardCharsets.UTF_8)).replace('_', '.');
    }
    
    private List<AggregationRequest> aggregationRequests(List<ResolvedFacet> facets) {
        List<AggregationRequest> result = new ArrayList<>();
        boolean typeRequested = false;
        for (ResolvedFacet resolved : facets) {
            ArdFacetRequest facet = resolved.request();
            if ("type".equals(facet.getField())) {
                if (typeRequested) {
                    continue;
                }
                typeRequested = true;
                result.add(new AggregationRequest(AGGREGATION_TYPE_RESOURCE, "resourceType",
                    ResourceKind.values().length, 1));
                result.add(new AggregationRequest(AGGREGATION_TYPE_AGENT_PRIMARY,
                    "metadata.primaryArtifactKind", 2, 1));
                continue;
            }
            String canonicalField = canonicalFacetField(facet.getField());
            if (canonicalField != null) {
                result.add(new AggregationRequest(AGGREGATION_FACET_PREFIX + resolved.original(),
                    canonicalField,
                    facet.getLimit(), facet.getMinCount()));
            }
        }
        return result;
    }
    
    private String canonicalFacetField(String field) {
        if ("type".equals(field)) {
            return "resourceType";
        }
        if ("version".equals(field)) {
            return "resourceVersion";
        }
        if ("source".equals(field)) {
            return null;
        }
        return field;
    }
    
    private ArdExploreResponse.FacetResult facet(AggregationResult result,
        ArdFacetRequest request, String original, List<ResourceKind> allowedKinds) {
        String constantValue = protocolFacetValue(request.getField());
        if (constantValue != null) {
            return constantFacet(constantValue, result.getTotalMatched(), request);
        }
        if ("type".equals(request.getField())) {
            return typeFacet(result, request, allowedKinds);
        }
        ArdExploreResponse.FacetResult facet = new ArdExploreResponse.FacetResult();
        List<ArdExploreResponse.FacetBucket> buckets = new ArrayList<>();
        Aggregation aggregation = result.getAggregations().get(AGGREGATION_FACET_PREFIX + original);
        if (aggregation != null) {
            for (AggregationBucket aggregated : aggregation.getBuckets()) {
                ArdExploreResponse.FacetBucket bucket = new ArdExploreResponse.FacetBucket();
                bucket.setValue(protocolFacetValue(request.getField(), aggregated.getValue()));
                bucket.setCount(aggregated.getCount());
                buckets.add(bucket);
            }
        }
        facet.setBuckets(buckets);
        facet.setOtherCount(aggregation == null ? 0 : aggregation.getOtherCount());
        return facet;
    }
    
    private ArdExploreResponse.FacetResult typeFacet(AggregationResult result,
        ArdFacetRequest request, List<ResourceKind> allowedKinds) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        int agentCount = 0;
        Aggregation resourceAggregation =
            result.getAggregations().get(AGGREGATION_TYPE_RESOURCE);
        if (resourceAggregation != null) {
            for (AggregationBucket bucket : resourceAggregation.getBuckets()) {
                if (Constants.Agent.RESOURCE_TYPE_AGENT.equals(bucket.getValue())) {
                    agentCount = bucket.getCount();
                } else {
                    addCount(counts, resourceKind(bucket.getValue()).mediaType,
                        bucket.getCount());
                }
            }
        }
        List<ResourceKind> agentKinds = agentKinds(allowedKinds);
        if (agentCount > 0 && agentKinds.size() == 1) {
            addCount(counts, agentKinds.get(0).mediaType, agentCount);
        } else if (agentCount > 0) {
            addPrimaryAgentCounts(result, counts, agentCount);
        }
        return countedFacet(counts, request);
    }
    
    private void addPrimaryAgentCounts(AggregationResult result, Map<String, Integer> counts,
        int agentCount) {
        int represented = 0;
        Aggregation primaryAggregation =
            result.getAggregations().get(AGGREGATION_TYPE_AGENT_PRIMARY);
        if (primaryAggregation != null) {
            for (AggregationBucket bucket : primaryAggregation.getBuckets()) {
                String mediaType = mediaTypeForArtifactKind(bucket.getValue());
                if (mediaType != null) {
                    addCount(counts, mediaType, bucket.getCount());
                    represented += bucket.getCount();
                }
            }
        }
        if (represented < agentCount) {
            addCount(counts, ArdProtocolConstants.MEDIA_TYPE_NACOS_AGENT,
                agentCount - represented);
        }
    }
    
    private List<ResourceKind> agentKinds(List<ResourceKind> kinds) {
        List<ResourceKind> result = new ArrayList<>();
        for (ResourceKind kind : kinds) {
            if (kind.artifactKind != null) {
                result.add(kind);
            }
        }
        return result;
    }
    
    private String mediaTypeForArtifactKind(String artifactKind) {
        for (ResourceKind kind : ResourceKind.values()) {
            if (artifactKind != null && artifactKind.equals(kind.artifactKind)) {
                return kind.mediaType;
            }
        }
        return null;
    }
    
    private void addCount(Map<String, Integer> counts, String value, int count) {
        counts.put(value, counts.getOrDefault(value, 0) + count);
    }
    
    private ArdExploreResponse.FacetResult countedFacet(Map<String, Integer> counts,
        ArdFacetRequest request) {
        List<Map.Entry<String, Integer>> sorted = new ArrayList<>();
        for (Map.Entry<String, Integer> count : counts.entrySet()) {
            if (count.getValue() >= request.getMinCount()) {
                sorted.add(count);
            }
        }
        sorted.sort((left, right) -> {
            int countComparison = Integer.compare(right.getValue(), left.getValue());
            return countComparison == 0 ? left.getKey().compareTo(right.getKey())
                : countComparison;
        });
        ArdExploreResponse.FacetResult facet = new ArdExploreResponse.FacetResult();
        List<ArdExploreResponse.FacetBucket> buckets = new ArrayList<>();
        int otherCount = 0;
        for (int i = 0; i < sorted.size(); i++) {
            Map.Entry<String, Integer> count = sorted.get(i);
            if (i < request.getLimit()) {
                ArdExploreResponse.FacetBucket bucket = new ArdExploreResponse.FacetBucket();
                bucket.setValue(count.getKey());
                bucket.setCount(count.getValue());
                buckets.add(bucket);
            } else {
                otherCount += count.getValue();
            }
        }
        facet.setBuckets(buckets);
        facet.setOtherCount(otherCount);
        return facet;
    }
    
    private String protocolFacetValue(String field) {
        return "source".equals(field) ? sourceUri() : null;
    }
    
    private String protocolFacetValue(String field, String value) {
        return "type".equals(field) ? resourceKind(value).mediaType : value;
    }
    
    private ArdExploreResponse.FacetResult constantFacet(String value, int totalMatched,
        ArdFacetRequest request) {
        ArdExploreResponse.FacetResult facet = new ArdExploreResponse.FacetResult();
        List<ArdExploreResponse.FacetBucket> buckets = new ArrayList<>();
        if (StringUtils.isNotBlank(value) && totalMatched >= request.getMinCount()) {
            ArdExploreResponse.FacetBucket bucket = new ArdExploreResponse.FacetBucket();
            bucket.setValue(value);
            bucket.setCount(totalMatched);
            buckets.add(bucket);
        }
        facet.setBuckets(buckets);
        facet.setOtherCount(0);
        return facet;
    }
    
    private boolean equalsIgnoreCase(List<String> values, String expected) {
        if (values == null || StringUtils.isBlank(expected)) {
            return false;
        }
        String normalizedExpected = normalize(expected);
        for (String value : values) {
            if (normalizedExpected.equals(normalize(value))) {
                return true;
            }
        }
        return false;
    }
    
    private String normalize(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT);
    }
    
    private ArdSearchResponse searchResponse(List<ArdSearchResult> results,
        String nextCursor) {
        ArdSearchResponse response = new ArdSearchResponse();
        response.setReferrals(Collections.emptyList());
        ArdEntryRenderer.validateEntries(results);
        response.setResults(results);
        response.setPageToken(nextCursor);
        return response;
    }
    
    private ArdListResponse listResponse(List<ArdCatalogEntry> items, String nextCursor,
        Integer total) {
        ArdListResponse response = new ArdListResponse();
        ArdEntryRenderer.validateEntries(items);
        response.setItems(items);
        response.setTotal(total);
        response.setPageToken(nextCursor);
        return response;
    }
    
    private List<String> allResourceTypes() {
        return resourceTypes(Arrays.asList(ResourceKind.values()));
    }
    
    private int positiveInt(String key, int defaultValue) {
        String value = property(key, String.valueOf(defaultValue));
        try {
            return Math.max(1, Integer.parseInt(value));
        } catch (Exception ignored) {
            return defaultValue;
        }
    }
    
    private String stringValue(Object value) {
        return value == null ? null : String.valueOf(value);
    }
    
    private String firstNotBlank(String first, String second) {
        return StringUtils.isNotBlank(first) ? first : second;
    }
    
    private String formatTimestamp(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant().toString();
    }
    
    private enum ResourceKind {
        
        AGENT_A2A(Constants.Agent.RESOURCE_TYPE_AGENT,
            ArdProtocolConstants.MEDIA_TYPE_A2A_AGENT_CARD,
            AgentArtifactBuilder.ARTIFACT_KIND_A2A_AGENT_CARD),
        
        AGENT_NACOS(Constants.Agent.RESOURCE_TYPE_AGENT,
            ArdProtocolConstants.MEDIA_TYPE_NACOS_AGENT,
            AgentArtifactBuilder.ARTIFACT_KIND_NACOS_AGENT),
        
        SKILL(AiResourceConstants.RESOURCE_TYPE_SKILL,
            ArdProtocolConstants.MEDIA_TYPE_SKILL_PACKAGE),
        
        PROMPT(AiResourceConstants.RESOURCE_TYPE_PROMPT, ArdProtocolConstants.MEDIA_TYPE_PROMPT),
        
        MCP(AiResourceConstants.RESOURCE_TYPE_MCP, ArdProtocolConstants.MEDIA_TYPE_MCP);
        
        private final String resourceType;
        
        private final String mediaType;
        
        private final String artifactKind;
        
        ResourceKind(String resourceType, String mediaType) {
            this(resourceType, mediaType, null);
        }
        
        ResourceKind(String resourceType, String mediaType, String artifactKind) {
            this.resourceType = resourceType;
            this.mediaType = mediaType;
            this.artifactKind = artifactKind;
        }
    }
    
    private static class SearchContext {
        
        String namespaceId;
        
        String text;
        
        List<ArdQueryMapper.Filter> filter;
        
        List<ResourceKind> kinds;
        
        List<String> resourceTypes;
        
        int pageSize;
        
        String pageToken;
    }
    
    private record ResolvedFacet(String original, ArdFacetRequest request, ArdFilterPath path) {
    }
    
    private static class ExploreContext extends SearchContext {
        
        private List<ResolvedFacet> facets;
    }
    
    private static class ListContext extends SearchContext {
        
        private String orderBy;
        
        private boolean orderDescending;
        
        private Instant createdAfter;
        
        private Instant updatedAfter;
    }
    
}
