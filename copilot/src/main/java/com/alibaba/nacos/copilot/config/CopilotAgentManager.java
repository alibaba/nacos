/*
 * Copyright 1999-2025 Alibaba Group Holding Ltd.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.alibaba.nacos.copilot.config;

import com.alibaba.nacos.common.utils.StringUtils;
import com.alibaba.nacos.copilot.connection.ConnectionSource;
import com.alibaba.nacos.copilot.connection.ConnectionTable;
import com.alibaba.nacos.copilot.connection.CopilotConnectionInfo;
import com.alibaba.nacos.copilot.connection.CopilotConnectionStatus;
import com.alibaba.nacos.copilot.connection.CopilotModelConnection;
import com.alibaba.nacos.copilot.connection.CopilotModelResolver;
import com.alibaba.nacos.copilot.connection.CopilotModelRouter;
import com.alibaba.nacos.copilot.connection.CredentialSource;
import com.alibaba.nacos.copilot.connection.DefaultCopilotModelRouter;
import com.alibaba.nacos.copilot.connection.LegacyConfigProviderReader;
import com.alibaba.nacos.copilot.connection.ProviderReadContext;
import com.alibaba.nacos.copilot.connection.ProviderReaderAggregator;
import com.alibaba.nacos.copilot.connection.SelectionSource;
import com.alibaba.nacos.copilot.util.CopilotConnectionIdUtil;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.model.Model;
import io.agentscope.core.studio.StudioManager;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.bind.BindResult;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Consumer;

/**
 * Copilot agent manager that manages AgentScope agents with dynamic configuration.
 *
 * @author nacos
 */
@Component
public class CopilotAgentManager {
    
    private static final Logger LOGGER = LoggerFactory.getLogger(CopilotAgentManager.class);
    
    private static final String CONFIG_PREFIX = "nacos.copilot";
    
    private static final Duration STUDIO_INIT_TIMEOUT = Duration.ofSeconds(10);
    
    private static final String STUDIO_DEFAULT_PROJECT = "NacosCopilot";
    
    private final CopilotConfigStorage configStorage;
    private final ProviderReaderAggregator providerReaders;
    private final CopilotModelResolver modelResolver;
    private final CopilotModelRouter modelRouter;
    private final ConfigurableEnvironment environment;
    
    private final Executor studioExecutor;
    
    private final Duration studioInitTimeout;
    
    private final ScheduledExecutorService studioDeadlineExecutor;
    
    private final AtomicLong studioGeneration = new AtomicLong();
    
    private volatile StudioInitAttempt studioAttempt;
    
    private volatile RuntimeSnapshot snapshot = RuntimeSnapshot.empty();
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
    
    private volatile String activeStudioUrl;
    private volatile String activeStudioProject;
    
    private final Object studioStateLock = new Object();
    
    @Autowired
    public CopilotAgentManager(CopilotConfigStorage configStorage,
        ProviderReaderAggregator providerReaders, CopilotModelResolver modelResolver,
        CopilotModelRouter modelRouter, ConfigurableEnvironment environment) {
        this(configStorage, providerReaders, modelResolver, modelRouter, environment,
            newStudioExecutor());
    }
    
    CopilotAgentManager(CopilotConfigStorage configStorage,
        ProviderReaderAggregator providerReaders, CopilotModelResolver modelResolver,
        CopilotModelRouter modelRouter, ConfigurableEnvironment environment,
        Executor studioExecutor) {
        this(configStorage, providerReaders, modelResolver, modelRouter, environment,
            studioExecutor, STUDIO_INIT_TIMEOUT);
    }
    
    CopilotAgentManager(CopilotConfigStorage configStorage,
        ProviderReaderAggregator providerReaders, CopilotModelResolver modelResolver,
        CopilotModelRouter modelRouter, ConfigurableEnvironment environment,
        Executor studioExecutor, Duration studioInitTimeout) {
        this(configStorage, providerReaders, modelResolver, modelRouter, environment,
            studioExecutor, studioInitTimeout, studioExecutor instanceof ExecutorService
                ? newStudioDeadlineExecutor() : null);
    }
    
    CopilotAgentManager(CopilotConfigStorage configStorage,
        ProviderReaderAggregator providerReaders, CopilotModelResolver modelResolver,
        CopilotModelRouter modelRouter, ConfigurableEnvironment environment,
        Executor studioExecutor, Duration studioInitTimeout,
        ScheduledExecutorService studioDeadlineExecutor) {
        this.configStorage = configStorage;
        this.providerReaders = providerReaders;
        this.modelResolver = modelResolver;
        this.modelRouter = modelRouter;
        this.environment = environment;
        this.studioExecutor = studioExecutor;
        this.studioInitTimeout = studioInitTimeout;
        this.studioDeadlineExecutor = studioDeadlineExecutor;
    }
    
    private static Executor newStudioExecutor() {
        return Executors.newCachedThreadPool(runnable -> {
            Thread thread = new Thread(runnable, "nacos-copilot-studio-init");
            thread.setDaemon(true);
            return thread;
        });
    }
    
    private static ScheduledExecutorService newStudioDeadlineExecutor() {
        return Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "nacos-copilot-studio-deadline");
            thread.setDaemon(true);
            return thread;
        });
    }
    
    /**
     * Schedule AgentScope Studio initialization when the configured endpoint changed since the
     * last successful initialization, or when the initialized state was cleared after a failure.
     *
     * <p>Initialization runs on its own thread with a deadline, so a slow or failing Studio does
     * not block saving or model calls. Each refresh supersedes earlier work: a task that is still
     * pending, or one that finishes after the configuration changed, must not record the
     * superseded endpoint. A hung attempt is abandoned instead of occupying the worker for the
     * next endpoint.
     */
    private void initStudio(CopilotProperties config, long generation) {
        String studioUrl = config == null ? null : config.getStudioUrl();
        String studioProject;
        StudioInitAttempt attempt;
        synchronized (studioStateLock) {
            // The generation is assigned when the snapshot is published. A refresh that is
            // delayed between publication and this call is already superseded and must not
            // cancel the newer endpoint or restore a cleared one.
            if (generation != studioGeneration.get()) {
                LOGGER.debug("Skipping superseded AgentScope Studio refresh");
                return;
            }
            cancelStudioAttempt();
            if (config == null) {
                releaseStudioIfNoLongerDesired(null);
                return;
            }
            if (StringUtils.isBlank(studioUrl)) {
                LOGGER.debug("Studio URL is not configured, skipping Studio initialization");
                releaseStudioIfNoLongerDesired(null);
                return;
            }
            studioProject = StringUtils.isBlank(config.getStudioProject())
                ? STUDIO_DEFAULT_PROJECT : config.getStudioProject();
            attempt = new StudioInitAttempt(generation);
            studioAttempt = attempt;
        }
        Runnable task = () -> initializeStudio(attempt, studioUrl, studioProject);
        if (studioExecutor instanceof ExecutorService) {
            attempt.task = ((ExecutorService) studioExecutor).submit(task);
            scheduleStudioDeadline(attempt);
        } else {
            studioExecutor.execute(task);
        }
    }
    
    /**
     * Abandon an initialization that has not finished. The underlying SDK call can not be
     * cancelled through its public API, so it may keep running until its own read timeout; it is
     * detached from the manager, can not publish the endpoint, and does not occupy the worker used
     * by the latest configuration.
     */
    private void cancelStudioAttempt() {
        StudioInitAttempt previous = studioAttempt;
        if (previous == null || previous.finished || previous.abandoned) {
            return;
        }
        previous.abandoned = true;
        Future<?> task = previous.task;
        if (task != null) {
            task.cancel(true);
        }
    }
    
    private void scheduleStudioDeadline(StudioInitAttempt attempt) {
        if (studioDeadlineExecutor == null) {
            return;
        }
        try {
            studioDeadlineExecutor.schedule(() -> abandonStudioAttempt(attempt),
                studioInitTimeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to schedule the AgentScope Studio initialization deadline: {}",
                sanitizedReason(e, null));
        }
    }
    
    private void abandonStudioAttempt(StudioInitAttempt attempt) {
        if (attempt.finished || attempt.abandoned) {
            return;
        }
        // Mark and cancel before deciding ownership: a successor may take over while the SDK
        // call is cancelled, and the stale attempt must not tear down that successor.
        attempt.abandoned = true;
        Future<?> task = attempt.task;
        if (task != null) {
            task.cancel(true);
        }
        synchronized (studioStateLock) {
            if (attempt.finished || studioAttempt != attempt
                || attempt.generation != studioGeneration.get()) {
                return;
            }
            activeStudioUrl = null;
            activeStudioProject = null;
            LOGGER.warn("AgentScope Studio initialization did not finish within {} ms and was "
                + "abandoned; the SDK call may keep running until its own timeout",
                studioInitTimeout.toMillis());
            shutDownStudio("expired");
        }
    }
    
    private void shutDownStudio(String reason) {
        try {
            // StudioManager.shutdown() does not unregister the global StudioMessageHook, so a
            // late SDK completion can still leave that hook behind.
            StudioManager.shutdown();
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to shut down the {} AgentScope Studio: {}", reason,
                sanitizedReason(e, null));
        }
    }
    
    /**
     * Stop reporting to a Studio endpoint that the current configuration no longer declares.
     * Clearing the endpoint must not leave a late initialization or the previous endpoint
     * active; a newer endpoint is initialized by its own scheduled task.
     */
    private void releaseStudioIfNoLongerDesired(String desiredUrl) {
        if (activeStudioUrl != null && activeStudioUrl.equals(desiredUrl)) {
            return;
        }
        activeStudioUrl = null;
        activeStudioProject = null;
        if (!StudioManager.isInitialized()) {
            return;
        }
        try {
            StudioManager.shutdown();
            LOGGER.info("AgentScope Studio was shut down because the configured endpoint changed");
        } catch (RuntimeException e) {
            LOGGER.warn("Failed to shut down the superseded AgentScope Studio: {}",
                sanitizedReason(e, null));
        }
    }
    
    private void initializeStudio(StudioInitAttempt attempt, String studioUrl,
        String studioProject) {
        long generation = attempt.generation;
        synchronized (studioStateLock) {
            if (studioAttempt != attempt || attempt.abandoned
                || generation != studioGeneration.get()) {
                LOGGER.debug("Skipping superseded AgentScope Studio initialization for {}",
                    studioUrl);
                return;
            }
            if (studioUrl.equals(activeStudioUrl) && studioProject.equals(activeStudioProject)
                && StudioManager.isInitialized()) {
                LOGGER.debug("AgentScope Studio is already initialized for {}", studioUrl);
                attempt.finished = true;
                return;
            }
        }
        try {
            LOGGER.info("Initializing AgentScope Studio with URL: {}, Project: {}", studioUrl,
                studioProject);
            StudioManager.init()
                .studioUrl(studioUrl)
                .project(studioProject)
                .runName("nacos_copilot_" + System.currentTimeMillis())
                .initialize()
                .block(studioInitTimeout);
            boolean current;
            synchronized (studioStateLock) {
                current = studioAttempt == attempt && !attempt.abandoned
                    && generation == studioGeneration.get();
                if (current) {
                    activeStudioUrl = studioUrl;
                    activeStudioProject = studioProject;
                    // Publish the endpoint and its "finished" state together, so a deadline
                    // that fires after this publish can not mistake the attempt for a timeout.
                    attempt.finished = true;
                }
            }
            if (!current) {
                LOGGER.info("Ignoring AgentScope Studio result for a superseded or expired "
                    + "configuration");
                releaseLateStudio(attempt, generation);
                return;
            }
            LOGGER.info("AgentScope Studio initialized successfully");
        } catch (Exception e) {
            synchronized (studioStateLock) {
                if (studioAttempt != attempt || attempt.abandoned
                    || generation != studioGeneration.get()) {
                    LOGGER.info("Ignoring AgentScope Studio failure for a superseded or expired "
                        + "configuration");
                    return;
                }
                // AgentScope shuts Studio down when initialization fails, so the cached
                // configuration no longer describes an active Studio and must not be reused.
                activeStudioUrl = null;
                activeStudioProject = null;
                LOGGER.warn("Failed to initialize AgentScope Studio: {}",
                    sanitizedReason(e, null));
                // The block deadline can interrupt the wait while the SDK call is still running,
                // so the SDK error cleanup may not have run; detach the client here.
                shutDownStudio("failed");
            }
        } finally {
            attempt.finished = true;
        }
    }
    
    /**
     * A late completion of an expired attempt can still publish SDK state. Detach it, but only
     * when no newer attempt owns the Studio, so a successor is never shut down.
     */
    private void releaseLateStudio(StudioInitAttempt attempt, long generation) {
        synchronized (studioStateLock) {
            if (attempt.abandoned && generation == studioGeneration.get()) {
                shutDownStudio("late");
            }
        }
    }
    
    /**
     * Load the initial configuration. A runtime failure here keeps the empty snapshot in
     * place (Copilot disabled) instead of failing this bean's initialization.
     */
    @PostConstruct
    public void init() {
        try {
            refreshConfig();
        } catch (RuntimeException e) {
            // A runtime failure during the initial refresh keeps the empty snapshot, so
            // Copilot stays disabled until the configuration is corrected. Deployment
            // properties that Spring binds eagerly still fail the application startup
            // during property binding, for example a non-boolean nacos.copilot.enabled.
            LOGGER.error("Failed to initialize Copilot configuration, Copilot stays disabled: {}",
                e.getMessage(), e);
        }
    }
    
    /**
     * Get current configuration.
     *
     * @return current CopilotProperties
     */
    public CopilotProperties getConfig() {
        return snapshot.getConfig();
    }
    
    /**
     * Get the sanitized connection metadata for the console.
     *
     * <p>The returned view never carries a credential, so it can be published through the
     * console API.
     *
     * @return connections in selection order and the one serving requests
     */
    public CopilotConnectionStatus getConnectionStatus() {
        RuntimeSnapshot current = snapshot;
        CopilotProperties config = current.getConfig();
        String selectedConnection = config == null ? null : config.getSelectedConnection();
        ConnectionTable connectionTable = current.getConnectionTable();
        List<CopilotConnectionInfo> connections = new ArrayList<>();
        for (CopilotModelConnection connection : connectionTable.getAll()) {
            connections.add(CopilotConnectionInfo.from(connection));
        }
        CopilotModelConnection active =
            config != null && config.isEnabled() ? modelRouter.route(connectionTable,
                selectedConnection) : null;
        return new CopilotConnectionStatus(connections,
            active == null ? null : active.getName(), selectedConnection,
            current.getSelectionSource());
    }
    
    /**
     * Get the name of the connection currently serving requests.
     *
     * @return routed connection name, or {@code null} when no connection can run
     */
    public String getActiveConnectionName() {
        return getConnectionStatus().getActiveConnection();
    }
    
    /**
     * Reload the effective configuration and rebuild the connection table.
     */
    public void refreshConfig() {
        CopilotProperties config;
        ConnectionTable connectionTable;
        long studioGenerationForRefresh;
        lock.writeLock().lock();
        try {
            ConfigurableEnvironment deployment = ProviderReadContext.captureDeployment(environment);
            EffectiveConfig effective = resolveEffectiveConfig(deployment);
            config = effective.properties;
            connectionTable = providerReaders.readAll(new ProviderReadContext(deployment, config,
                effective.legacyDeclared, effective.credentialSource));
            snapshot = new RuntimeSnapshot(config, connectionTable,
                resolveSelectionSource(config, effective.overrides.selectedConnection));
            // Bump the Studio generation together with the snapshot, so a refresh that is
            // delayed before initStudio can not supersede a newer one.
            studioGenerationForRefresh = studioGeneration.incrementAndGet();
        } finally {
            lock.writeLock().unlock();
        }
        warnOnIgnoredSelection(config, connectionTable);
        warnOnLegacyConnection(connectionTable);
        LOGGER.info("Copilot configuration refreshed");
        // Re-initialize Studio if URL changed (outside lock to avoid blocking)
        initStudio(config, studioGenerationForRefresh);
    }
    
    private void warnOnIgnoredSelection(CopilotProperties config,
        ConnectionTable connectionTable) {
        if (config == null || StringUtils.isBlank(config.getSelectedConnection())) {
            return;
        }
        String selected = config.getSelectedConnection();
        if (!CopilotConnectionIdUtil.isValid(selected)) {
            LOGGER.warn("Selected Copilot connection [{}] has invalid ID syntax, routing falls "
                + "back to the default selection order", selected);
            return;
        }
        CopilotModelConnection connection = connectionTable.get(selected);
        if (connection == null) {
            LOGGER.warn("Selected Copilot connection [{}] does not exist, routing falls back "
                + "to the default selection order", selected);
        } else if (!connection.isEnabled()) {
            LOGGER.warn("Selected Copilot connection [{}] is disabled, routing falls back to "
                + "the default selection order", selected);
        } else if (!connection.isConfigValid()) {
            LOGGER.warn("Selected Copilot connection [{}] has an invalid declaration ({}), "
                + "routing falls back to the default selection order", selected,
                connection.getInvalidReason());
        } else if (!DefaultCopilotModelRouter.isRunnable(connection)) {
            LOGGER.warn("Selected Copilot connection [{}] can not run in the current snapshot, "
                + "routing falls back to the default selection order", selected);
        }
    }
    
    private void warnOnLegacyConnection(ConnectionTable connectionTable) {
        CopilotModelConnection legacy =
            connectionTable.get(LegacyConfigProviderReader.CONNECTION_NAME);
        if (legacy == null || legacy.getSource() != ConnectionSource.LEGACY) {
            return;
        }
        LOGGER.warn("Copilot is using the deprecated legacy connection [{}]. Define connections "
            + "with nacos.copilot.connections.* and remove the legacy apiKey/model settings; "
            + "the legacy connection keeps working during the deprecation window.",
            legacy.getName());
    }
    
    /**
     * Create AgentScope agent with current configuration.
     *
     * @param systemPrompt system prompt (optional)
     * @return ReActAgent instance, or null if not configured
     */
    public ReActAgent createAgent(String systemPrompt) {
        RuntimeSnapshot current = snapshot;
        CopilotProperties config = current.getConfig();
        
        if (config == null || !config.isEnabled()) {
            LOGGER.warn("Copilot is disabled or not configured");
            return null;
        }
        
        List<CopilotModelConnection> candidates = modelRouter.candidates(
            current.getConnectionTable(), config.getSelectedConnection());
        if (candidates.isEmpty()) {
            LOGGER.warn("No runnable Copilot model connection");
            return null;
        }
        
        for (CopilotModelConnection connection : candidates) {
            try {
                Model model = modelResolver.resolve(connection);
                ReActAgent.Builder agentBuilder = ReActAgent.builder()
                    .name("CopilotAgent")
                    .model(model);
                if (StringUtils.isNotBlank(systemPrompt)) {
                    agentBuilder.sysPrompt(systemPrompt);
                }
                return agentBuilder.build();
            } catch (RuntimeException e) {
                // Construction happens before any request is sent, so the next candidate can
                // still serve. A sent request is never retried on another connection.
                LOGGER.warn("Failed to construct Copilot model for connection [{}]: {}",
                    connection.getName(), sanitizedReason(e, connection.getApiKey()));
            }
        }
        LOGGER.warn("No Copilot model connection could be constructed");
        return null;
    }
    
    private String sanitizedReason(Throwable throwable, String secret) {
        String reason = StringUtils.isBlank(throwable.getMessage())
            ? throwable.getClass().getSimpleName() : throwable.getMessage();
        if (StringUtils.isNotBlank(secret)) {
            reason = reason.replace(secret, "******");
        }
        return reason.length() > 200 ? reason.substring(0, 200) + "..." : reason;
    }
    
    /**
     * Check if Copilot is enabled and configured.
     *
     * @return true if enabled and configured
     */
    public boolean isEnabled() {
        RuntimeSnapshot current = snapshot;
        CopilotProperties config = current.getConfig();
        if (config == null || !config.isEnabled()) {
            return false;
        }
        return modelRouter.route(current.getConnectionTable(),
            config.getSelectedConnection()) != null;
    }
    
    /**
     * Report where the effective selection comes from.
     *
     * @param config             effective configuration
     * @param deploymentDeclared whether the deployment configuration declared a non-blank
     *                           selection
     * @return selection origin
     */
    private SelectionSource resolveSelectionSource(CopilotProperties config,
        boolean deploymentDeclared) {
        if (config == null || StringUtils.isBlank(config.getSelectedConnection())) {
            return SelectionSource.NONE;
        }
        return deploymentDeclared ? SelectionSource.DEPLOYMENT : SelectionSource.STORED;
    }
    
    /**
     * Get the effective configuration: each source is read once per refresh, then merged
     * field by field. The deployment configuration overrides the stored configuration for
     * the fields it declares, and the stored configuration overrides the defaults. An
     * explicit clear at the highest declaring source keeps the field empty and blocks the
     * lower sources.
     *
     * @return effective configuration with the deployment fields that were applied
     */
    private EffectiveConfig resolveEffectiveConfig(ConfigurableEnvironment deployment) {
        StoredCopilotConfig stored = readStoredConfig();
        CopilotProperties effective = new CopilotProperties();
        applyStoredConfig(stored, effective);
        DeploymentOverrides overrides = applyDeploymentConfig(deployment, effective);
        effective.setApiKeyCleared(resolveApiKeyCleared(stored, overrides, effective)
            ? Boolean.TRUE : null);
        String environmentKey = deployment.getProperty(ProviderReadContext.ENV_API_KEY);
        boolean legacyDeclared = overrides.apiKey || overrides.model
            || (stored != null && (stored.declares(StoredCopilotConfig.API_KEY)
                || stored.declares(StoredCopilotConfig.MODEL)
                || Boolean.TRUE.equals(stored.getProperties().getApiKeyCleared())))
            || StringUtils.isNotBlank(environmentKey);
        CredentialSource credentialSource = null;
        if (StringUtils.isNotBlank(effective.getApiKey())) {
            credentialSource = overrides.apiKey
                ? CredentialSource.DEPLOYMENT : CredentialSource.CONSOLE;
        } else if (!Boolean.TRUE.equals(effective.getApiKeyCleared())
            && StringUtils.isNotBlank(environmentKey)) {
            credentialSource = CredentialSource.ENVIRONMENT;
        }
        return new EffectiveConfig(effective, overrides, legacyDeclared, credentialSource);
    }
    
    private StoredCopilotConfig readStoredConfig() {
        if (configStorage == null || !configStorage.isAvailable()) {
            return null;
        }
        return configStorage.getSnapshot();
    }
    
    /**
     * Apply the stored fields the document actually declares. Values are kept as declared,
     * so a blank value clears the field instead of falling back to a lower source.
     */
    private void applyStoredConfig(StoredCopilotConfig stored, CopilotProperties target) {
        if (stored == null) {
            return;
        }
        if (stored.declares(StoredCopilotConfig.ENABLED)) {
            Object enabled = stored.getRaw(StoredCopilotConfig.ENABLED);
            if (enabled instanceof Boolean) {
                target.setEnabled((Boolean) enabled);
            } else if (enabled != null) {
                LOGGER.warn("Ignoring stored Copilot enabled value [{}] because it is not a "
                    + "boolean", enabled);
            }
        }
        if (stored.declares(StoredCopilotConfig.DEFAULT_NAMESPACE)) {
            target.setDefaultNamespace(
                clearable(stored.getRaw(StoredCopilotConfig.DEFAULT_NAMESPACE)));
        }
        if (stored.declares(StoredCopilotConfig.API_KEY)) {
            target.setApiKey(clearable(stored.getRaw(StoredCopilotConfig.API_KEY)));
        }
        if (stored.declares(StoredCopilotConfig.MODEL)) {
            target.setModel(clearable(stored.getRaw(StoredCopilotConfig.MODEL)));
        }
        if (stored.declares(StoredCopilotConfig.STUDIO_URL)) {
            target.setStudioUrl(clearable(stored.getRaw(StoredCopilotConfig.STUDIO_URL)));
        }
        if (stored.declares(StoredCopilotConfig.STUDIO_PROJECT)) {
            target.setStudioProject(clearable(stored.getRaw(StoredCopilotConfig.STUDIO_PROJECT)));
        }
        if (stored.declares(StoredCopilotConfig.SELECTED_CONNECTION)) {
            target.setSelectedConnection(
                clearable(stored.getRaw(StoredCopilotConfig.SELECTED_CONNECTION)));
        }
    }
    
    /**
     * Normalize a declared string value: a missing or blank value means the field is
     * cleared.
     */
    private String clearable(Object value) {
        if (value == null) {
            return null;
        }
        String text = value.toString().trim();
        return text.isEmpty() ? null : text;
    }
    
    /**
     * The effective credential is blocked from the environment fallback when the highest
     * source that declares it clears it.
     */
    private boolean resolveApiKeyCleared(StoredCopilotConfig stored,
        DeploymentOverrides overrides, CopilotProperties effective) {
        if (overrides.apiKey) {
            return StringUtils.isBlank(effective.getApiKey());
        }
        if (stored != null && stored.declares(StoredCopilotConfig.API_KEY)) {
            return StringUtils.isBlank(effective.getApiKey());
        }
        return stored != null && Boolean.TRUE.equals(stored.getProperties().getApiKeyCleared());
    }
    
    /**
     * Apply the deployment configuration fields that are declared, so that every other
     * field keeps its stored or default value. A declared blank string clears the field
     * instead of counting as not declared.
     *
     * @param target configuration to update
     * @return which fields the deployment configuration declared
     */
    private DeploymentOverrides applyDeploymentConfig(ConfigurableEnvironment deployment,
        CopilotProperties target) {
        Binder binder = Binder.get(deployment);
        applyDeploymentBoolean(deployment, binder, CONFIG_PREFIX + ".enabled", target);
        applyDeploymentString(binder, CONFIG_PREFIX + ".default-namespace",
            target::setDefaultNamespace);
        BindResult<String> apiKey = binder.bind(CONFIG_PREFIX + ".api-key", String.class);
        if (apiKey.isBound()) {
            target.setApiKey(clearable(apiKey.get()));
        }
        boolean modelDeclared =
            applyDeploymentString(binder, CONFIG_PREFIX + ".model", target::setModel);
        applyDeploymentString(binder, CONFIG_PREFIX + ".studio-url", target::setStudioUrl);
        applyDeploymentString(binder, CONFIG_PREFIX + ".studio-project",
            target::setStudioProject);
        BindResult<String> selectedConnection =
            binder.bind(CONFIG_PREFIX + ".selected-connection", String.class);
        if (selectedConnection.isBound()) {
            target.setSelectedConnection(clearable(selectedConnection.get()));
        }
        DeploymentOverrides overrides = new DeploymentOverrides();
        overrides.apiKey = apiKey.isBound();
        overrides.model = modelDeclared;
        // A blank deployment selection clears the stored selection, so it only counts as a
        // deployment-scope value when it actually selects a connection.
        overrides.selectedConnection =
            selectedConnection.isBound() && StringUtils.isNotBlank(selectedConnection.get());
        return overrides;
    }
    
    private boolean applyDeploymentString(Binder binder, String key, Consumer<String> setter) {
        BindResult<String> result = binder.bind(key, String.class);
        if (result.isBound()) {
            setter.accept(clearable(result.get()));
        }
        return result.isBound();
    }
    
    private void applyDeploymentBoolean(ConfigurableEnvironment deployment, Binder binder,
        String key, CopilotProperties target) {
        BindResult<Boolean> result = binder.bind(key, Boolean.class);
        if (result.isBound()) {
            target.setEnabled(result.get());
            return;
        }
        if (deployment.containsProperty(key)) {
            throw new IllegalStateException("Deployment Copilot value for [" + key
                + "] must be a boolean");
        }
    }
    
    /**
     * Release the AgentScope Studio client on shutdown.
     */
    @PreDestroy
    public void destroy() {
        synchronized (studioStateLock) {
            studioGeneration.incrementAndGet();
            cancelStudioAttempt();
        }
        if (studioDeadlineExecutor != null) {
            studioDeadlineExecutor.shutdownNow();
        }
        if (studioExecutor instanceof ExecutorService) {
            ((ExecutorService) studioExecutor).shutdownNow();
        }
        if (StudioManager.isInitialized()) {
            StudioManager.shutdown();
        }
    }
    
    /**
     * One Studio initialization attempt. An attempt that exceeds the deadline or is superseded is
     * abandoned: it may not publish its endpoint even if it completes later.
     */
    private static final class StudioInitAttempt {
        
        private final long generation;
        
        private volatile Future<?> task;
        
        private volatile boolean abandoned;
        
        private volatile boolean finished;
        
        private StudioInitAttempt(long generation) {
            this.generation = generation;
        }
    }
    
    /**
     * Configuration and connection table published together, so a request never mixes two
     * configuration generations.
     */
    private static final class RuntimeSnapshot {
        
        private static final RuntimeSnapshot EMPTY =
            new RuntimeSnapshot(null, ConnectionTable.empty(), SelectionSource.NONE);
        
        private final CopilotProperties config;
        
        private final ConnectionTable connectionTable;
        
        private final SelectionSource selectionSource;
        
        private RuntimeSnapshot(CopilotProperties config, ConnectionTable connectionTable,
            SelectionSource selectionSource) {
            this.config = config;
            this.connectionTable = connectionTable;
            this.selectionSource = selectionSource;
        }
        
        private static RuntimeSnapshot empty() {
            return EMPTY;
        }
        
        private CopilotProperties getConfig() {
            return config;
        }
        
        private ConnectionTable getConnectionTable() {
            return connectionTable;
        }
        
        private SelectionSource getSelectionSource() {
            return selectionSource;
        }
    }
    
    /**
     * Effective configuration plus the fields the deployment configuration declared.
     */
    private static final class EffectiveConfig {
        
        private final CopilotProperties properties;
        
        private final DeploymentOverrides overrides;
        
        private final boolean legacyDeclared;
        
        private final CredentialSource credentialSource;
        
        private EffectiveConfig(CopilotProperties properties, DeploymentOverrides overrides,
            boolean legacyDeclared, CredentialSource credentialSource) {
            this.properties = properties;
            this.overrides = overrides;
            this.legacyDeclared = legacyDeclared;
            this.credentialSource = credentialSource;
        }
    }
    
    /**
     * Deployment fields that were explicitly bound during this refresh.
     */
    private static final class DeploymentOverrides {
        
        private boolean apiKey;
        
        private boolean model;
        
        private boolean selectedConnection;
    }
}
