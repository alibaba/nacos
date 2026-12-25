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

package com.alibaba.nacos.nativeimage;

import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.jdbc.EmbeddedDatabaseConnection;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.MapPropertySource;

import javax.tools.JavaCompiler;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.stream.Stream;

/**
 * Forked Maven build helper. Never packaged into the application or Native runtime classpath.
 */
public final class NacosNativeBuild {
    
    private static final String AUTO_CONFIGURATION_EXCLUSIONS = "spring.autoconfigure.exclude";
    
    private static final String ADDITIONAL_OPTIONS_PROPERTY = "nacos.native.options";
    
    private static final String LEGACY_HEAP_PROPERTY = "nacos.native.build.heap";
    
    private static final String LEGACY_PARALLELISM_PROPERTY = "nacos.native.build.parallelism";
    
    private NacosNativeBuild() {
    }
    
    /**
     * Generate and compile all selected application contexts in a dedicated JVM.
     *
     * @param args native output directory, application classes and experimental Derby options
     * @throws Exception when generation, validation or compilation fails
     */
    public static void main(String[] args) throws Exception {
        if (args.length != 3) {
            throw new IllegalArgumentException(
                "Expected native output, application classes and Derby options");
        }
        rejectLegacyBuildProperties();
        Path output = Path.of(args[0]);
        Path generated = output.resolve("aot");
        AdditionalOptions additional = loadAdditionalOptions();
        for (String warning : additional.warnings) {
            System.out.println("WARNING: " + warning);
        }
        Path optionsFile = output.resolve("options.args");
        Files.deleteIfExists(optionsFile);
        boolean derby = Boolean.getBoolean("nacos.native.derby.experimental");
        NacosApplicationAotProcessor.generate(generated,
            context -> configureDatasourceAutoConfiguration(context, derby));
        Properties manifest = new Properties();
        try (InputStream input = Files.newInputStream(generated.resolve("resources/")
            .resolve(NacosAotInitializer.INDEX))) {
            manifest.load(input);
        }
        validateCapabilities(manifest, derby);
        String baseOptions = derby ? Files.readString(Path.of(args[2]))
            : "# No experimental runtime class loading.\n";
        Files.writeString(optionsFile, appendAdditionalOptions(baseOptions, additional.content));
        writeClasspath(output.resolve("classpath.args"),
            System.getProperty("nacos.native.classpath"));
        Path classes = output.resolve("classes");
        copyTree(Path.of(args[1]), classes);
        assembleGeneratedArtifacts(generated, classes);
        compileGeneratedSources(generated, classes, System.getProperty("java.class.path"));
        try (OutputStream stream =
            Files.newOutputStream(output.resolve("aot-manifest.properties"))) {
            manifest.store(stream,
                "Native structural configuration; connection details remain external");
        }
        Properties build = new Properties();
        build.setProperty("nacos.native.classifier",
            classifier(System.getProperty("os.name"), System.getProperty("os.arch")));
        try (OutputStream stream = Files.newOutputStream(output.resolve("build.properties"))) {
            build.store(stream, "Native build platform");
        }
    }
    
    static void rejectLegacyBuildProperties() {
        rejectLegacyProperty(LEGACY_HEAP_PROPERTY,
            "Build property nacos.native.build.heap has been removed. Use a -J-Xmx option "
                + "in the file configured by nacos.native.options instead "
                + "(the default remains -J-Xmx8g).");
        rejectLegacyProperty(LEGACY_PARALLELISM_PROPERTY,
            "Build property nacos.native.build.parallelism has been removed. Use a "
                + "--parallelism option in the file configured by nacos.native.options "
                + "instead (the default remains --parallelism=2).");
    }
    
    private static void rejectLegacyProperty(String key, String message) {
        if (System.getProperty(key) != null) {
            throw new IllegalArgumentException(message);
        }
    }
    
    static AdditionalOptions loadAdditionalOptions() throws IOException {
        String configured = System.getProperty(ADDITIONAL_OPTIONS_PROPERTY);
        if (configured == null || configured.isBlank()) {
            return AdditionalOptions.EMPTY;
        }
        Path file;
        try {
            file = Path.of(configured);
        } catch (InvalidPathException e) {
            throw new IllegalArgumentException(
                "Invalid nacos.native.options path: " + configured, e);
        }
        return loadAdditionalOptions(file);
    }
    
    static AdditionalOptions loadAdditionalOptions(Path file) throws IOException {
        if (!Files.exists(file)) {
            throw new IllegalArgumentException(
                "nacos.native.options file does not exist: " + file);
        }
        if (!Files.isRegularFile(file)) {
            throw new IllegalArgumentException(
                "nacos.native.options must be a regular file: " + file);
        }
        String content;
        try {
            content = readAdditionalOptions(file);
        } catch (IOException e) {
            throw new IllegalArgumentException(
                "Cannot read nacos.native.options file " + file + ": " + e.getMessage(), e);
        }
        List<String> warnings = new ArrayList<>();
        validateAdditionalArguments(file, content, warnings);
        return new AdditionalOptions(content, warnings);
    }
    
    private static String readAdditionalOptions(Path file) throws IOException {
        byte[] bytes = Files.readAllBytes(file);
        try {
            return StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            throw new IllegalArgumentException(
                "nacos.native.options file is not valid UTF-8: " + file, e);
        }
    }
    
    private static void validateAdditionalArguments(Path file, String content,
        List<String> warnings) {
        if (content.indexOf('\0') >= 0) {
            throw malformedOptions(file, "contains a NUL character");
        }
        List<String> tokens = parseAdditionalArguments(file, content);
        for (int i = 0; i < tokens.size(); i++) {
            String token = tokens.get(i);
            rejectNestedArgumentFile(file, token);
            if (!token.startsWith("-")) {
                throw unsupportedOption(file, token,
                    "positional arguments are not supported; the entry point and image name "
                        + "are managed by the Nacos build");
            }
            String option = optionName(token);
            String conflict = conflictReason(option);
            if (conflict != null) {
                throw unsupportedOption(file, token, conflict);
            }
            warnExactReachabilityMetadata(file, option, warnings);
            i += consumeSeparateValues(file, tokens, i, option);
        }
    }
    
    private static List<String> parseAdditionalArguments(Path file, String content) {
        List<String> tokens = new ArrayList<>();
        StringBuilder token = new StringBuilder();
        boolean inToken = false;
        char quote = 0;
        for (int i = 0; i < content.length(); i++) {
            char current = content.charAt(i);
            if (quote != 0) {
                if (current == '\\' && i + 1 < content.length()) {
                    char next = content.charAt(i + 1);
                    if (next == quote || next == '\\') {
                        token.append(next);
                        i++;
                    } else {
                        token.append(current);
                    }
                    continue;
                }
                if (current == quote) {
                    quote = 0;
                } else {
                    token.append(current);
                }
                inToken = true;
                continue;
            }
            if (current == '#' && !inToken) {
                while (i < content.length() && content.charAt(i) != '\n') {
                    i++;
                }
                continue;
            }
            if (Character.isWhitespace(current)) {
                if (inToken) {
                    tokens.add(token.toString());
                    token.setLength(0);
                    inToken = false;
                }
                continue;
            }
            if (current == '"' || current == '\'') {
                quote = current;
                inToken = true;
                continue;
            }
            token.append(current);
            inToken = true;
        }
        if (quote != 0) {
            throw malformedOptions(file, "unterminated quote");
        }
        if (inToken) {
            tokens.add(token.toString());
        }
        return tokens;
    }
    
    private static int consumeSeparateValues(Path file, List<String> tokens, int index,
        String option) {
        int values;
        boolean required;
        if ("--exclude-config".equals(option)) {
            values = 2;
            required = true;
        } else if ("--initialize-at-build-time".equals(option)
            || "--initialize-at-run-time".equals(option) || "--features".equals(option)) {
            values = 1;
            required = false;
        } else if (option.startsWith("-H:") && !option.startsWith("-H:+")
            && !option.startsWith("-H:-")) {
            values = 1;
            required = false;
        } else {
            return 0;
        }
        String current = tokens.get(index);
        if (current.contains("=")) {
            return 0;
        }
        if (index + values >= tokens.size()) {
            if (required) {
                throw malformedOptions(file,
                    "option " + current + " requires " + values + " value(s)");
            }
            return 0;
        }
        if (!required && tokens.get(index + 1).startsWith("-")) {
            return 0;
        }
        for (int offset = 1; offset <= values; offset++) {
            rejectNestedArgumentFile(file, tokens.get(index + offset));
        }
        return values;
    }
    
    private static String optionName(String token) {
        int equals = token.indexOf('=');
        return equals < 0 ? token : token.substring(0, equals);
    }
    
    private static String conflictReason(String option) {
        switch (option) {
            case "-cp":
            case "-classpath":
            case "--class-path":
            case "-p":
            case "--module-path":
            case "--upgrade-module-path":
            case "-m":
            case "--module":
            case "--add-modules":
            case "--limit-modules":
                return "classpath and module options are managed by the Nacos build";
            case "-o":
            case "--output":
            case "-H:Name":
            case "-H:Path":
            case "--shared":
            case "-shared":
            case "--fallback":
            case "--no-fallback":
            case "--main-class":
            case "-H:MainClass":
                return "image output, entry point and packaging options are managed by the "
                    + "Nacos build";
            default:
                if (option.startsWith("-H:") && option.contains("ConfigurationFile")) {
                    return "reachability metadata configuration is managed by the Nacos build; "
                        + "use nacos.native.metadata for additional metadata directories";
                }
                return null;
        }
    }
    
    private static void warnExactReachabilityMetadata(Path file, String option,
        List<String> warnings) {
        if (!"--exact-reachability-metadata".equals(option)
            && !option.contains("ExactReachabilityMetadata")) {
            return;
        }
        String warning = "nacos.native.options file " + file + " uses " + option
            + "; exact reachability metadata mode is diagnostic and not recommended for "
            + "release builds.";
        if (!warnings.contains(warning)) {
            warnings.add(warning);
        }
    }
    
    private static void rejectNestedArgumentFile(Path file, String token) {
        if (token.startsWith("@")) {
            throw unsupportedOption(file, token,
                "nested argument files (@file) are not supported; pass a single options file "
                    + "via nacos.native.options");
        }
    }
    
    private static IllegalArgumentException unsupportedOption(Path file, String token,
        String reason) {
        return new IllegalArgumentException(
            "Unsupported option in nacos.native.options file " + file + ": " + token + " ("
                + reason + ")");
    }
    
    private static IllegalArgumentException malformedOptions(Path file, String reason) {
        return new IllegalArgumentException(
            "Malformed nacos.native.options file " + file + ": " + reason);
    }
    
    static String appendAdditionalOptions(String baseOptions, String additionalOptions) {
        String base = baseOptions == null ? "" : baseOptions;
        if (additionalOptions == null || additionalOptions.isEmpty()) {
            return base;
        }
        StringBuilder result = new StringBuilder(base);
        if (!base.isEmpty() && !base.endsWith("\n")) {
            result.append('\n');
        }
        result.append(additionalOptions);
        if (!additionalOptions.endsWith("\n")) {
            result.append('\n');
        }
        return result.toString();
    }
    
    static void configureDatasourceAutoConfiguration(ConfigurableApplicationContext context,
        boolean experimentalDerby) {
        Binder binder = Binder.get(context.getEnvironment());
        if (experimentalDerby
            || EmbeddedDatabaseConnection
                .get(context.getClassLoader()) != EmbeddedDatabaseConnection.NONE
            || binder.bind("spring.datasource", Bindable.mapOf(String.class, Object.class))
                .isBound()) {
            return;
        }
        // Nacos manages its own pools. Without a configured or embedded Spring datasource,
        // Boot's fallback pool cannot determine a JDBC URL or driver at Native startup.
        var exclusions = new LinkedHashSet<>(binder.bind(AUTO_CONFIGURATION_EXCLUSIONS,
            Bindable.listOf(String.class)).orElse(List.of()));
        exclusions.add(DataSourceAutoConfiguration.class.getName());
        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource(
            "nacosNativeDatasource",
            Map.of(AUTO_CONFIGURATION_EXCLUSIONS, exclusions.toArray(String[]::new))));
    }
    
    static void writeClasspath(Path file, String classpath) throws IOException {
        if (classpath == null || classpath.isBlank()) {
            throw new IllegalArgumentException("Missing Native runtime classpath");
        }
        String escaped = classpath.replace("\\", "\\\\").replace("\"", "\\\"");
        Files.writeString(file, "-cp\n\"" + escaped + "\"\n");
    }
    
    static void validateCapabilities(Properties manifest, boolean experimentalDerby) {
        if (!"CONSOLE".equals(manifest.getProperty("deployment"))
            && "derby".equals(manifest.getProperty("datasource")) && !experimentalDerby) {
            throw new IllegalArgumentException(
                "Embedded Derby Native requires a toolchain with experimental "
                    + "runtime class loading and -Dnacos.native.derby.experimental=true; "
                    + "or choose an external datasource. Ordinary JVM Derby is unaffected.");
        }
    }
    
    static String classifier(String operatingSystem, String architecture) {
        String name = operatingSystem.toLowerCase(Locale.ROOT);
        String platform = name.contains("mac") ? "macos" : name.contains("windows") ? "windows"
            : name.contains("linux") ? "linux" : name.replaceAll("[^a-z0-9]+", "-");
        String arch = "amd64".equals(architecture) ? "x86_64"
            : "arm64".equals(architecture) ? "aarch64" : architecture;
        return platform + "-" + arch;
    }
    
    static void assembleGeneratedArtifacts(Path generated, Path classes) throws IOException {
        copyTree(generated.resolve("resources"), classes);
        try (Stream<Path> children = Files.list(generated)) {
            for (Path phase : children.filter(Files::isDirectory).sorted().toList()) {
                copyTree(phase.resolve("resources"), classes);
                copyTree(phase.resolve("classes"), classes);
            }
        }
    }
    
    static void copyTree(Path source, Path destination) throws IOException {
        if (!Files.isDirectory(source)) {
            return;
        }
        try (Stream<Path> files = Files.walk(source)) {
            for (Path file : files.filter(Files::isRegularFile).sorted().toList()) {
                Path target = destination.resolve(source.relativize(file));
                Files.createDirectories(target.getParent());
                Files.copy(file, target, StandardCopyOption.REPLACE_EXISTING);
            }
        }
    }
    
    static void compileGeneratedSources(Path generated, Path classes, String classpath)
        throws IOException {
        List<Path> sources;
        try (Stream<Path> files = Files.walk(generated)) {
            sources = files.filter(file -> file.toString().endsWith(".java")).sorted().toList();
        }
        if (sources.isEmpty()) {
            throw new IllegalStateException("No generated AOT sources in " + generated);
        }
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) {
            throw new IllegalStateException(
                "A full JDK is required to compile generated AOT sources");
        }
        Files.createDirectories(classes);
        try (StandardJavaFileManager manager = compiler.getStandardFileManager(null, null, null)) {
            List<String> options = new ArrayList<>(List.of("--release", "17", "-parameters",
                "-classpath", classes + java.io.File.pathSeparator + classpath,
                "-d", classes.toString()));
            boolean compiled = compiler.getTask(null, manager, null, options, null,
                manager.getJavaFileObjectsFromPaths(sources)).call();
            if (!compiled) {
                throw new IllegalStateException("Generated AOT source compilation failed");
            }
        }
    }
    
    static final class AdditionalOptions {
        
        static final AdditionalOptions EMPTY = new AdditionalOptions("", List.of());
        
        final String content;
        
        final List<String> warnings;
        
        AdditionalOptions(String content, List<String> warnings) {
            this.content = content;
            this.warnings = List.copyOf(warnings);
        }
    }
}
