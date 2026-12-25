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

import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Reports version mismatches between bundled reachability metadata directories and the resolved
 * Native build classpath. The check is advisory: mismatches are warnings and never fail the build.
 */
public final class NativeMetadataVersionCheck {
    
    private static final String METADATA_FILE = "reachability-metadata.json";
    
    private static final String NACOS_GROUP = "com.alibaba.nacos";
    
    private static final String JDK_GROUP = "jdk";
    
    private static final String MAVEN_PREFIX = "META-INF/maven/";
    
    private static final String POM_PROPERTIES = "/pom.properties";
    
    private static final String STEP_SUMMARY_ENV = "GITHUB_STEP_SUMMARY";
    
    private NativeMetadataVersionCheck() {
    }
    
    /**
     * Scan the metadata directories, print the warnings and write the report.
     *
     * @param args metadata root, classpath args file, local repository, baseline file and report
     *             file
     * @throws Exception when the inputs cannot be read or are malformed
     */
    public static void main(String[] args) throws Exception {
        String summary = System.getenv(STEP_SUMMARY_ENV);
        run(args, summary == null || summary.isBlank() ? null : Path.of(summary));
    }
    
    static void run(String[] args, Path stepSummary) throws Exception {
        if (args.length != 5) {
            throw new IllegalArgumentException("Expected metadata root, classpath args, local "
                + "repository, baseline file and report file");
        }
        long start = System.nanoTime();
        Path metadataRoot = Path.of(args[0]);
        List<String> classpath = parseClasspathArgs(Path.of(args[1]));
        Set<Path> unresolved = new LinkedHashSet<>();
        Map<String, String> resolved = resolveArtifacts(classpath, Path.of(args[2]), unresolved);
        Set<String> baseline = readBaseline(Path.of(args[3]));
        Result result = scan(metadataRoot, resolved, baseline);
        result.unresolvedJars.addAll(unresolved);
        result.scanNanos = System.nanoTime() - start;
        System.out.println(formatText(result));
        String markdown = formatMarkdown(result);
        Path report = Path.of(args[4]);
        if (report.getParent() != null) {
            Files.createDirectories(report.getParent());
        }
        Files.writeString(report, markdown, StandardCharsets.UTF_8);
        if (stepSummary != null) {
            appendSummary(stepSummary, markdown);
        }
    }
    
    static List<String> parseClasspathArgs(Path file) throws IOException {
        List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        String quoted = null;
        for (int i = 0; i < lines.size() && quoted == null; i++) {
            if ("-cp".equals(lines.get(i).trim())) {
                for (int j = i + 1; j < lines.size(); j++) {
                    if (!lines.get(j).isBlank()) {
                        quoted = lines.get(j);
                        break;
                    }
                }
            }
        }
        if (quoted == null) {
            throw new IllegalArgumentException("Missing -cp entry in " + file);
        }
        String classpath = unquote(quoted);
        if (classpath.isBlank()) {
            return List.of();
        }
        return Arrays.asList(classpath.split(Pattern.quote(File.pathSeparator)));
    }
    
    private static String unquote(String value) {
        String text = value.trim();
        if (text.length() >= 2 && text.startsWith("\"") && text.endsWith("\"")) {
            text = text.substring(1, text.length() - 1);
        }
        StringBuilder result = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char current = text.charAt(i);
            if (current == '\\' && i + 1 < text.length()) {
                char next = text.charAt(i + 1);
                if (next == '"' || next == '\\') {
                    result.append(next);
                    i++;
                    continue;
                }
            }
            result.append(current);
        }
        return result.toString();
    }
    
    static Map<String, String> resolveArtifacts(List<String> classpath, Path localRepository,
        Set<Path> unresolved) throws IOException {
        Map<String, String> resolved = new LinkedHashMap<>();
        Path repository = localRepository.toAbsolutePath().normalize();
        for (String entry : classpath) {
            if (entry == null || entry.isBlank() || !entry.endsWith(".jar")) {
                continue;
            }
            Path jar = Path.of(entry).toAbsolutePath().normalize();
            if (!Files.isRegularFile(jar)) {
                continue;
            }
            Coordinates coordinates = coordinatesFromRepository(jar, repository);
            if (coordinates == null) {
                coordinates = coordinatesFromJar(jar);
            }
            if (coordinates == null) {
                unresolved.add(jar);
                continue;
            }
            resolved.putIfAbsent(coordinates.groupId + ":" + coordinates.artifactId,
                coordinates.version);
        }
        return resolved;
    }
    
    private static Coordinates coordinatesFromRepository(Path jar, Path repository) {
        if (!jar.startsWith(repository)) {
            return null;
        }
        Path relative = repository.relativize(jar);
        int count = relative.getNameCount();
        if (count < 4) {
            return null;
        }
        StringBuilder groupId = new StringBuilder();
        for (int i = 0; i < count - 3; i++) {
            if (i > 0) {
                groupId.append('.');
            }
            groupId.append(relative.getName(i));
        }
        return new Coordinates(groupId.toString(), relative.getName(count - 3).toString(),
            relative.getName(count - 2).toString());
    }
    
    private static Coordinates coordinatesFromJar(Path jar) throws IOException {
        List<Coordinates> found = new ArrayList<>();
        try (JarFile jarFile = new JarFile(jar.toFile())) {
            for (JarEntry entry : java.util.Collections.list(jarFile.entries())) {
                String name = entry.getName();
                if (!name.startsWith(MAVEN_PREFIX) || !name.endsWith(POM_PROPERTIES)) {
                    continue;
                }
                String[] parts = name.split("/");
                if (parts.length != 5) {
                    continue;
                }
                Properties properties = new Properties();
                try (Reader reader = new InputStreamReader(jarFile.getInputStream(entry),
                    StandardCharsets.UTF_8)) {
                    properties.load(reader);
                }
                String groupId = properties.getProperty("groupId");
                String artifactId = properties.getProperty("artifactId");
                String version = properties.getProperty("version");
                if (groupId != null && artifactId != null && version != null) {
                    found.add(new Coordinates(groupId, artifactId, version));
                }
            }
        }
        if (found.size() == 1) {
            return found.get(0);
        }
        String fileName = jar.getFileName().toString();
        List<Coordinates> matching = new ArrayList<>();
        for (Coordinates coordinates : found) {
            if (fileName.equals(coordinates.artifactId + "-" + coordinates.version + ".jar")) {
                matching.add(coordinates);
            }
        }
        return matching.size() == 1 ? matching.get(0) : null;
    }
    
    static Set<String> readBaseline(Path file) throws IOException {
        if (!Files.isRegularFile(file)) {
            return Set.of();
        }
        Set<String> entries = new LinkedHashSet<>();
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            String trimmed = line.trim();
            if (!trimmed.isEmpty() && !trimmed.startsWith("#")) {
                entries.add(trimmed);
            }
        }
        return entries;
    }
    
    static Result scan(Path metadataRoot, Map<String, String> resolved, Set<String> baseline)
        throws IOException {
        if (!Files.isDirectory(metadataRoot)) {
            throw new IllegalArgumentException("Metadata root is not a directory: " + metadataRoot);
        }
        List<Path> metadataFiles;
        try (Stream<Path> walk = Files.walk(metadataRoot)) {
            metadataFiles = walk.filter(path -> Files.isRegularFile(path)
                && METADATA_FILE.equals(path.getFileName().toString())).sorted().toList();
        }
        Result result = new Result();
        Set<String> observedBaseline = new LinkedHashSet<>();
        for (Path metadataFile : metadataFiles) {
            String relative = metadataRoot.relativize(metadataFile).normalize().toString()
                .replace(File.separatorChar, '/');
            String[] parts = relative.split("/");
            int ownerDepth = parts.length - 1;
            if (ownerDepth == 2) {
                if (NACOS_GROUP.equals(parts[0]) || JDK_GROUP.equals(parts[0])) {
                    continue;
                }
                throw new IllegalArgumentException(
                    "Only Nacos and JDK metadata directories may omit the version: " + relative);
            }
            if (ownerDepth != 3) {
                throw new IllegalArgumentException(
                    "Unexpected metadata directory layout: " + relative);
            }
            String groupId = parts[0];
            String artifactId = parts[1];
            String metadataVersion = parts[2];
            String dependency = groupId + ":" + artifactId;
            String directory = groupId + "/" + artifactId + "/" + metadataVersion;
            String resolvedVersion = resolved.get(dependency);
            if (resolvedVersion == null) {
                result.skipped.add(directory);
                continue;
            }
            if (resolvedVersion.equals(metadataVersion)) {
                result.matched++;
                continue;
            }
            String baselineKey = dependency + ":" + metadataVersion + "=" + resolvedVersion;
            boolean baselined = baseline.contains(baselineKey);
            if (baselined) {
                observedBaseline.add(baselineKey);
            }
            result.mismatches.add(
                new Mismatch(dependency, directory, metadataVersion, resolvedVersion, baselined));
        }
        result.mismatches.sort(Comparator.comparing((Mismatch mismatch) -> mismatch.dependency)
            .thenComparing(mismatch -> mismatch.directory));
        result.skipped = new ArrayList<>(new TreeSet<>(result.skipped));
        result.staleBaseline = baseline.stream().filter(entry -> !observedBaseline.contains(entry))
            .sorted().toList();
        return result;
    }
    
    static String formatText(Result result) {
        StringBuilder text = new StringBuilder();
        text.append("Native reachability metadata version check: ").append(result.matched)
            .append(" matched, ").append(result.mismatches.size()).append(" mismatched, ")
            .append(result.skipped.size()).append(" not on the Native classpath; scan time ")
            .append(formatDuration(result.scanNanos)).append('.');
        if (!result.mismatches.isEmpty()) {
            text.append("\nVersion mismatches (warnings only, the build is not failed):");
            for (Mismatch mismatch : result.mismatches) {
                text.append("\n  ").append(mismatch.dependency).append(": metadata directory ")
                    .append(mismatch.directory).append(" (version ")
                    .append(mismatch.metadataVersion).append("), resolved ")
                    .append(mismatch.resolvedVersion).append(" [")
                    .append(mismatch.baselined ? "baseline" : "new").append(']');
            }
        }
        if (!result.skipped.isEmpty()) {
            text.append("\nNot on the Native classpath (skipped): ")
                .append(String.join(", ", result.skipped));
        }
        if (!result.staleBaseline.isEmpty()) {
            text.append("\nBaseline entries no longer observed (can be removed): ")
                .append(String.join(", ", result.staleBaseline));
        }
        if (!result.unresolvedJars.isEmpty()) {
            text.append("\nClasspath jars without resolved coordinates (skipped): ")
                .append(result.unresolvedJars.size());
        }
        return text.toString();
    }
    
    static String formatMarkdown(Result result) {
        StringBuilder markdown = new StringBuilder();
        markdown.append("### Native reachability metadata version check\n\n");
        markdown.append("- Matched: ").append(result.matched).append('\n');
        markdown.append("- Mismatched: ").append(result.mismatches.size()).append('\n');
        markdown.append("- Not on the Native classpath (skipped): ").append(result.skipped.size())
            .append('\n');
        markdown.append("- Unresolved classpath JARs: ").append(result.unresolvedJars.size())
            .append('\n');
        markdown.append("- Scan time: ").append(formatDuration(result.scanNanos)).append("\n\n");
        if (result.mismatches.isEmpty()) {
            if (result.matched == 0) {
                markdown.append("No versioned metadata directories could be compared.\n");
            } else {
                markdown.append("All ").append(result.matched)
                    .append(" checked versioned metadata directories match the resolved Native ")
                    .append("classpath.\n");
            }
        } else {
            markdown.append("Version mismatches are warnings only and do not fail the build.\n\n");
            markdown
                .append(
                    "| Dependency coordinates | Metadata directory | Metadata directory version | ")
                .append("Resolved version | Status |\n");
            markdown.append("| --- | --- | --- | --- | --- |\n");
            for (Mismatch mismatch : result.mismatches) {
                markdown.append("| `").append(mismatch.dependency).append("` | `")
                    .append(mismatch.directory).append("` | ").append(mismatch.metadataVersion)
                    .append(" | ").append(mismatch.resolvedVersion).append(" | ")
                    .append(mismatch.baselined ? "baseline" : "new").append(" |\n");
            }
        }
        if (!result.staleBaseline.isEmpty()) {
            markdown.append("\nBaseline entries no longer observed (can be removed): ")
                .append(String.join(", ", result.staleBaseline)).append('\n');
        }
        return markdown.toString();
    }
    
    private static String formatDuration(long nanos) {
        return String.format(Locale.ROOT, "%.1f ms", nanos / 1_000_000.0);
    }
    
    static void appendSummary(Path summary, String markdown) {
        try {
            Files.writeString(summary, markdown, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            System.err.println(
                "Could not append Native metadata version check to the CI summary: " + e);
        }
    }
    
    private static final class Coordinates {
        
        private final String groupId;
        
        private final String artifactId;
        
        private final String version;
        
        private Coordinates(String groupId, String artifactId, String version) {
            this.groupId = groupId;
            this.artifactId = artifactId;
            this.version = version;
        }
    }
    
    static final class Mismatch {
        
        final String dependency;
        
        final String directory;
        
        final String metadataVersion;
        
        final String resolvedVersion;
        
        final boolean baselined;
        
        Mismatch(String dependency, String directory, String metadataVersion,
            String resolvedVersion,
            boolean baselined) {
            this.dependency = dependency;
            this.directory = directory;
            this.metadataVersion = metadataVersion;
            this.resolvedVersion = resolvedVersion;
            this.baselined = baselined;
        }
    }
    
    static final class Result {
        
        long scanNanos;
        
        int matched;
        
        List<Mismatch> mismatches = new ArrayList<>();
        
        List<String> skipped = new ArrayList<>();
        
        List<String> staleBaseline = new ArrayList<>();
        
        List<Path> unresolvedJars = new ArrayList<>();
    }
}
