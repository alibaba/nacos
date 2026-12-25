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

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NativeMetadataVersionCheckTest {
    
    @TempDir
    Path temporary;
    
    @Test
    void shouldMatchVersionedMetadataWithRepositoryJar() throws Exception {
        Path repository = temporary.resolve("repository");
        Path jar = createRepositoryJar(repository, "org.example", "example-lib", "2.0.0");
        Path classpathArgs = writeClasspath(jar);
        Path metadataRoot = temporary.resolve("metadata");
        writeMetadata(metadataRoot, "org.example/example-lib/2.0.0");
        Set<Path> unresolved = new LinkedHashSet<>();
        Map<String, String> resolved = NativeMetadataVersionCheck.resolveArtifacts(
            NativeMetadataVersionCheck.parseClasspathArgs(classpathArgs),
            repository, unresolved);
        NativeMetadataVersionCheck.Result result = NativeMetadataVersionCheck.scan(metadataRoot,
            resolved, Set.of());
        assertEquals(1, result.matched);
        assertEquals(0, result.mismatches.size());
        assertEquals(0, result.skipped.size());
        assertTrue(unresolved.isEmpty());
        String markdown = NativeMetadataVersionCheck.formatMarkdown(result);
        assertTrue(markdown.contains("- Unresolved classpath JARs: 0"));
        assertTrue(markdown.contains(
            "All 1 checked versioned metadata directories match the resolved Native classpath"));
    }
    
    @Test
    void shouldKeepFirstClasspathVersionAndIgnoreNonJarEntries() throws Exception {
        Path repository = temporary.resolve("repository");
        Path first = createRepositoryJar(repository, "org.example", "example-lib", "2.0.0");
        Path second = createRepositoryJar(repository, "org.example", "example-lib", "3.0.0");
        Path classes = temporary.resolve("classes");
        Files.createDirectories(classes);
        Path classpathArgs = writeClasspath(classes, first, second);
        Path metadataRoot = temporary.resolve("metadata");
        writeMetadata(metadataRoot, "org.example/example-lib/2.0.0");
        Set<Path> unresolved = new LinkedHashSet<>();
        Map<String, String> resolved = NativeMetadataVersionCheck.resolveArtifacts(
            NativeMetadataVersionCheck.parseClasspathArgs(classpathArgs), repository, unresolved);
        NativeMetadataVersionCheck.Result result = NativeMetadataVersionCheck.scan(metadataRoot,
            resolved, Set.of());
        assertEquals(1, result.matched);
        assertEquals(0, result.mismatches.size());
        assertTrue(unresolved.isEmpty());
    }
    
    @Test
    void shouldWarnOnMismatchAndWriteReportWithoutFailing() throws Exception {
        Path repository = temporary.resolve("repository");
        Path jar = createRepositoryJar(repository, "org.example", "example-lib", "2.0.0");
        Path classpathArgs = writeClasspath(jar);
        Path metadataRoot = temporary.resolve("metadata");
        writeMetadata(metadataRoot, "org.example/example-lib/1.0.0");
        Path baseline = temporary.resolve("baseline.txt");
        Files.writeString(baseline, "# comments and blank lines are ignored\n\n",
            StandardCharsets.UTF_8);
        Path report = temporary.resolve("nested/report.md");
        Path summary = temporary.resolve("summary.md");
        NativeMetadataVersionCheck.run(new String[] {metadataRoot.toString(),
            classpathArgs.toString(), repository.toString(), baseline.toString(),
            report.toString()}, summary);
        String markdown = Files.readString(report, StandardCharsets.UTF_8);
        assertTrue(markdown.contains(
            "| `org.example:example-lib` | `org.example/example-lib/1.0.0` | 1.0.0 | 2.0.0 | new |"));
        assertTrue(markdown.contains("warnings only and do not fail the build"));
        assertTrue(Files.readString(summary, StandardCharsets.UTF_8).contains(
            "| `org.example:example-lib` | `org.example/example-lib/1.0.0` | 1.0.0 | 2.0.0 | new |"));
    }
    
    @Test
    void shouldMarkBaselinedMismatchAndReportStaleEntries() throws Exception {
        Path repository = temporary.resolve("repository");
        Path jar = createRepositoryJar(repository, "org.example", "example-lib", "2.0.0");
        Path classpathArgs = writeClasspath(jar);
        Path metadataRoot = temporary.resolve("metadata");
        writeMetadata(metadataRoot, "org.example/example-lib/1.0.0");
        Path baseline = temporary.resolve("baseline.txt");
        Files.writeString(baseline,
            "org.example:example-lib:1.0.0=2.0.0\norg.example:removed-lib:1.0.0=2.0.0\n",
            StandardCharsets.UTF_8);
        Set<Path> unresolved = new LinkedHashSet<>();
        Map<String, String> resolved = NativeMetadataVersionCheck.resolveArtifacts(
            NativeMetadataVersionCheck.parseClasspathArgs(classpathArgs), repository, unresolved);
        NativeMetadataVersionCheck.Result result = NativeMetadataVersionCheck.scan(metadataRoot,
            resolved, NativeMetadataVersionCheck.readBaseline(baseline));
        assertEquals(1, result.mismatches.size());
        assertTrue(result.mismatches.get(0).baselined);
        assertEquals(List.of("org.example:removed-lib:1.0.0=2.0.0"), result.staleBaseline);
        String text = NativeMetadataVersionCheck.formatText(result);
        assertTrue(text.contains("[baseline]"));
        assertTrue(text.contains("org.example:removed-lib:1.0.0=2.0.0"));
        assertFalse(text.contains("[new]"));
        String markdown = NativeMetadataVersionCheck.formatMarkdown(result);
        assertTrue(markdown.contains("| baseline |"));
        assertTrue(markdown.contains("Baseline entries no longer observed"));
    }
    
    @Test
    void shouldSkipUnversionedOwnersAndDependenciesNotOnClasspath() throws Exception {
        Path metadataRoot = temporary.resolve("metadata");
        writeMetadata(metadataRoot, "com.alibaba.nacos/nacos-native");
        writeMetadata(metadataRoot, "jdk/runtime");
        writeMetadata(metadataRoot, "org.apache.derby/derby/10.16.1.1");
        NativeMetadataVersionCheck.Result result = NativeMetadataVersionCheck.scan(metadataRoot,
            Map.of(), Set.of());
        assertEquals(0, result.matched);
        assertEquals(0, result.mismatches.size());
        assertEquals(List.of("org.apache.derby/derby/10.16.1.1"), result.skipped);
    }
    
    @Test
    void shouldRejectUnknownUnversionedMetadataDirectory() throws Exception {
        Path metadataRoot = temporary.resolve("metadata");
        writeMetadata(metadataRoot, "org.thirdparty/unknown-lib");
        assertThrows(IllegalArgumentException.class,
            () -> NativeMetadataVersionCheck.scan(metadataRoot, Map.of(), Set.of()));
    }
    
    @Test
    void shouldResolvePluginJarFromPomPropertiesOutsideRepository() throws Exception {
        Path pluginJar = temporary.resolve("plugin-lib-2.1.0.jar");
        try (JarOutputStream stream = new JarOutputStream(Files.newOutputStream(pluginJar))) {
            stream.putNextEntry(
                new JarEntry("META-INF/maven/org.plugin/plugin-lib/pom.properties"));
            stream.write(("groupId=org.plugin\nartifactId=plugin-lib\nversion=2.1.0\n")
                .getBytes(StandardCharsets.UTF_8));
            stream.closeEntry();
        }
        Path classpathArgs = writeClasspath(pluginJar);
        Path metadataRoot = temporary.resolve("metadata");
        writeMetadata(metadataRoot, "org.plugin/plugin-lib/2.1.0");
        Set<Path> unresolved = new LinkedHashSet<>();
        Map<String, String> resolved = NativeMetadataVersionCheck.resolveArtifacts(
            NativeMetadataVersionCheck.parseClasspathArgs(classpathArgs),
            temporary.resolve("repository"), unresolved);
        NativeMetadataVersionCheck.Result result = NativeMetadataVersionCheck.scan(metadataRoot,
            resolved, Set.of());
        assertEquals(1, result.matched);
        assertEquals(0, result.mismatches.size());
        assertTrue(unresolved.isEmpty());
    }
    
    @Test
    void shouldReportUnresolvedJarsAndNoComparisonInMarkdown() throws Exception {
        Path unknownJar = temporary.resolve("unknown.jar");
        try (JarOutputStream stream = new JarOutputStream(Files.newOutputStream(unknownJar))) {
            stream.putNextEntry(new JarEntry("placeholder"));
            stream.closeEntry();
        }
        Path classpathArgs = writeClasspath(unknownJar);
        Path metadataRoot = temporary.resolve("metadata");
        writeMetadata(metadataRoot, "org.example/example-lib/1.0.0");
        Set<Path> unresolved = new LinkedHashSet<>();
        Map<String, String> resolved = NativeMetadataVersionCheck.resolveArtifacts(
            NativeMetadataVersionCheck.parseClasspathArgs(classpathArgs),
            temporary.resolve("repository"), unresolved);
        NativeMetadataVersionCheck.Result result = NativeMetadataVersionCheck.scan(metadataRoot,
            resolved, Set.of());
        result.unresolvedJars.addAll(unresolved);
        assertEquals(1, unresolved.size());
        assertEquals(0, result.matched);
        String markdown = NativeMetadataVersionCheck.formatMarkdown(result);
        assertTrue(markdown.contains("- Unresolved classpath JARs: 1"));
        assertTrue(markdown.contains("No versioned metadata directories could be compared"));
        assertFalse(markdown.contains("match the resolved Native classpath"));
    }
    
    @Test
    void shouldReportNoComparisonWhenMetadataRootHasNoVersionedDirectory() throws Exception {
        Path metadataRoot = temporary.resolve("metadata");
        Files.createDirectories(metadataRoot);
        NativeMetadataVersionCheck.Result result = NativeMetadataVersionCheck.scan(metadataRoot,
            Map.of(), Set.of());
        String markdown = NativeMetadataVersionCheck.formatMarkdown(result);
        assertTrue(markdown.contains("- Unresolved classpath JARs: 0"));
        assertTrue(markdown.contains("No versioned metadata directories could be compared"));
        assertFalse(markdown.contains("match the resolved Native classpath"));
    }
    
    @Test
    void shouldAppendSummaryToExistingFile() throws Exception {
        Path summary = temporary.resolve("summary.md");
        Files.writeString(summary, "existing\n", StandardCharsets.UTF_8);
        NativeMetadataVersionCheck.appendSummary(summary, "### report\n");
        assertEquals("existing\n### report\n",
            Files.readString(summary, StandardCharsets.UTF_8));
    }
    
    private Path writeClasspath(Path... jars) throws IOException {
        String classpath = String.join(File.pathSeparator,
            Arrays.stream(jars).map(Path::toString).toList());
        Path file = temporary.resolve("classpath.args");
        NacosNativeBuild.writeClasspath(file, classpath);
        return file;
    }
    
    private static Path createRepositoryJar(Path repository, String groupId, String artifactId,
        String version) throws IOException {
        Path directory = repository.resolve(groupId.replace('.', '/')).resolve(artifactId)
            .resolve(version);
        Files.createDirectories(directory);
        Path jar = directory.resolve(artifactId + "-" + version + ".jar");
        Files.write(jar, new byte[0]);
        return jar;
    }
    
    private static void writeMetadata(Path metadataRoot, String owner) throws IOException {
        Path file = metadataRoot.resolve(owner).resolve("reachability-metadata.json");
        Files.createDirectories(file.getParent());
        Files.write(file, new byte[0]);
    }
}
