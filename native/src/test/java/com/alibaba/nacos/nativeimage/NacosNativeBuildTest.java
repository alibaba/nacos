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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import javax.sql.DataSource;
import javax.tools.ToolProvider;
import java.io.InputStream;

import java.net.URLClassLoader;
import java.io.File;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.times;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;

class NacosNativeBuildTest {
    
    @TempDir
    Path temporary;
    
    @Test
    void shouldOmitUnconfiguredSpringPoolWithoutAnEmbeddedDriver() {
        assertDatasourceBeans(Map.of(), false, false, false);
    }
    
    @Test
    void shouldKeepExplicitSpringDatasourceConfiguration() {
        assertDatasourceBeans(Map.of("spring.datasource.url", "jdbc:mysql://localhost/nacos"),
            false, false, true);
    }
    
    @Test
    void shouldKeepPluginDatasourceBean() {
        assertDatasourceBeans(Map.of(), false, true, false);
    }
    
    @Test
    void shouldKeepSpringDatasourceConfigurationForExperimentalDerby() {
        assertDatasourceBeans(Map.of(), true, false, true);
    }
    
    @Test
    void shouldKeepExistingAutoConfigurationExclusions() {
        try (AnnotationConfigApplicationContext context = newContextWithoutEmbeddedDrivers(
            Map.of("spring.autoconfigure.exclude[0]", "com.example.ExistingAutoConfiguration"))) {
            NacosNativeBuild.configureDatasourceAutoConfiguration(context, false);
            List<String> exclusions = Binder.get(context.getEnvironment())
                .bind("spring.autoconfigure.exclude", Bindable.listOf(String.class)).get();
            assertEquals(List.of("com.example.ExistingAutoConfiguration",
                DataSourceAutoConfiguration.class.getName()), exclusions);
        }
        try (AnnotationConfigApplicationContext context = newContextWithoutEmbeddedDrivers(
            Map.of("spring.autoconfigure.exclude[0]",
                DataSourceAutoConfiguration.class.getName()))) {
            NacosNativeBuild.configureDatasourceAutoConfiguration(context, false);
            List<String> exclusions = Binder.get(context.getEnvironment())
                .bind("spring.autoconfigure.exclude", Bindable.listOf(String.class)).get();
            assertEquals(List.of(DataSourceAutoConfiguration.class.getName()), exclusions);
        }
        assertDatasourceBeans(Map.of("spring.autoconfigure.exclude[0]",
            DataSourceAutoConfiguration.class.getName()), false, false, false);
    }
    
    private AnnotationConfigApplicationContext newContextWithoutEmbeddedDrivers(
        Map<String, Object> properties) {
        AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        context.setClassLoader(new ClassLoader(getClass().getClassLoader()) {
            
            @Override
            protected Class<?> loadClass(String name, boolean resolve)
                throws ClassNotFoundException {
                if (name.startsWith("org.apache.derby.") || name.startsWith("org.h2.")
                    || name.startsWith("org.hsqldb.")) {
                    throw new ClassNotFoundException(name);
                }
                return super.loadClass(name, resolve);
            }
        });
        context.getEnvironment().getPropertySources()
            .addFirst(new MapPropertySource("test", properties));
        return context;
    }
    
    private void assertDatasourceBeans(Map<String, Object> properties, boolean experimentalDerby,
        boolean plugin, boolean springPool) {
        try (AnnotationConfigApplicationContext context =
            newContextWithoutEmbeddedDrivers(properties)) {
            if (plugin) {
                context.registerBean("pluginDatasource", DataSource.class,
                    () -> new DriverManagerDataSource());
            }
            context.register(SpringDatasourceConfiguration.class);
            NacosNativeBuild.configureDatasourceAutoConfiguration(context, experimentalDerby);
            context.addBeanFactoryPostProcessor(factory -> {
                if (factory.containsBeanDefinition("dataSource")) {
                    factory.getBeanDefinition("dataSource").setLazyInit(true);
                }
            });
            context.refresh();
            assertEquals(springPool, context.containsBeanDefinition("dataSource"));
            assertEquals(plugin, context.containsBeanDefinition("pluginDatasource"));
        }
    }
    
    @ImportAutoConfiguration(DataSourceAutoConfiguration.class)
    static class SpringDatasourceConfiguration {
    }
    
    @Test
    void shouldCompileAndLoadGeneratedSourcesWithCopiedResources() throws Exception {
        Path generated = temporary.resolve("aot");
        write(generated, "resources/META-INF/nacos/aot/initializers.properties", "format=2");
        write(generated, "core/resources/core.txt", "core resource");
        write(generated, "web/resources/web.txt", "web resource");
        write(generated, "console/resources/console.txt", "console resource");
        write(generated, "aiRegistry/resources/registry.txt", "registry resource");
        write(generated, "console/classes/proxy.bin", "direct bytecode");
        write(generated, "core/sources/example/Core.java",
            "package example; public class Core { public static String value() { return \"core\"; } }");
        write(generated, "web/sources/example/Web.java",
            "package example; public class Web { public static String value() { return Core.value(); } }");
        Path output = temporary.resolve("compiled classes");
        NacosNativeBuild.assembleGeneratedArtifacts(generated, output);
        NacosNativeBuild.compileGeneratedSources(generated, output, "");
        assertEquals("format=2", Files.readString(output.resolve(NacosAotInitializer.INDEX)));
        assertEquals("direct bytecode", Files.readString(output.resolve("proxy.bin")));
        for (String resource : new String[] {"core.txt", "web.txt", "console.txt",
            "registry.txt"}) {
            assertTrue(Files.isRegularFile(output.resolve(resource)));
        }
        assertFalse(Files.exists(output.resolve("sources")));
        try (URLClassLoader loader =
            new URLClassLoader(new java.net.URL[] {output.toUri().toURL()}, null)) {
            assertEquals("core", loader.loadClass("example.Web").getMethod("value").invoke(null));
        }
    }
    
    @Test
    void shouldSupportConsoleOnlyArtifacts() throws Exception {
        Path generated = temporary.resolve("aot");
        write(generated, "console/resources/console.txt", "console");
        Path output = temporary.resolve("classes");
        NacosNativeBuild.assembleGeneratedArtifacts(generated, output);
        assertEquals("console", Files.readString(output.resolve("console.txt")));
        assertFalse(Files.exists(output.resolve("core")));
    }
    
    @Test
    void shouldFailWhenGeneratedSourcesAreMissingOrInvalid() throws Exception {
        Path generated = Files.createDirectory(temporary.resolve("aot"));
        Path output = temporary.resolve("classes");
        assertThrows(IllegalStateException.class,
            () -> NacosNativeBuild.compileGeneratedSources(generated, output, ""));
        write(generated, "core/sources/Invalid.java", "invalid Java source");
        assertThrows(IllegalStateException.class,
            () -> NacosNativeBuild.compileGeneratedSources(generated, output, ""));
    }
    
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldPrepareCompleteBuildOutput(boolean experimentalDerby) throws Exception {
        Path output = temporary.resolve("native output");
        Path generated = output.resolve("aot");
        String datasource = experimentalDerby ? "derby" : "mysql";
        write(generated, "resources/" + NacosAotInitializer.INDEX,
            "deployment=SERVER\ndatasource=" + datasource + "\ncore=example.Core\n");
        write(generated, "core/sources/example/Core.java", "package example; public class Core {}");
        write(generated, "core/classes/proxy.bin", "generated bytecode");
        Path application = temporary.resolve("application classes");
        write(application, "application.txt", "application resource");
        Path derbyOptions = temporary.resolve("derby.args");
        String experimentalOptions = "-H:+RuntimeClassLoading\n";
        Files.writeString(derbyOptions, experimentalOptions);
        String previousClasspath = System.getProperty("nacos.native.classpath");
        String previousExperimental = System.getProperty("nacos.native.derby.experimental");
        try (MockedStatic<NacosApplicationAotProcessor> processor =
            mockStatic(NacosApplicationAotProcessor.class)) {
            System.setProperty("nacos.native.classpath", application.toString());
            System.setProperty("nacos.native.derby.experimental",
                Boolean.toString(experimentalDerby));
            NacosNativeBuild.main(new String[] {output.toString(), application.toString(),
                derbyOptions.toString()});
            processor.verify(() -> NacosApplicationAotProcessor.generate(eq(generated), any()));
            Path classes = output.resolve("classes");
            assertTrue(Files.isRegularFile(classes.resolve("example/Core.class")));
            assertEquals("application resource",
                Files.readString(classes.resolve("application.txt")));
            assertEquals("generated bytecode", Files.readString(classes.resolve("proxy.bin")));
            Properties manifest = readProperties(output.resolve("aot-manifest.properties"));
            assertEquals(datasource, manifest.getProperty("datasource"));
            assertEquals(readProperties(classes.resolve(NacosAotInitializer.INDEX)), manifest);
            assertEquals(NacosNativeBuild.classifier(System.getProperty("os.name"),
                System.getProperty("os.arch")),
                readProperties(output.resolve("build.properties"))
                    .getProperty("nacos.native.classifier"));
            assertEquals("-cp\n\"" + application.toString().replace("\\", "\\\\")
                + "\"\n", Files.readString(output.resolve("classpath.args")));
            String options = Files.readString(output.resolve("options.args"));
            if (experimentalDerby) {
                assertEquals(experimentalOptions, options);
            } else {
                assertFalse(options.contains("RuntimeClassLoading"));
            }
        } finally {
            restoreProperty("nacos.native.classpath", previousClasspath);
            restoreProperty("nacos.native.derby.experimental", previousExperimental);
        }
    }
    
    @Test
    void shouldAppendAdditionalOptionsAndUseThemForOnlyOneBuild() throws Exception {
        Path output = temporary.resolve("native output");
        Path generated = output.resolve("aot");
        write(generated, "resources/" + NacosAotInitializer.INDEX,
            "deployment=SERVER\ndatasource=mysql\ncore=example.Core\n");
        write(generated, "core/sources/example/Core.java", "package example; public class Core {}");
        Path application = temporary.resolve("application classes");
        write(application, "application.txt", "application resource");
        Path optionsFile = temporary.resolve("directory with spaces/native options.args");
        Files.createDirectories(optionsFile.getParent());
        String additional = "# Custom options\n-march=compatibility\n--parallelism=4\n";
        Files.writeString(optionsFile, additional);
        String previousClasspath = System.getProperty("nacos.native.classpath");
        String previousExperimental = System.getProperty("nacos.native.derby.experimental");
        String previousOptions = System.getProperty("nacos.native.options");
        try (MockedStatic<NacosApplicationAotProcessor> processor =
            mockStatic(NacosApplicationAotProcessor.class)) {
            System.setProperty("nacos.native.classpath", application.toString());
            System.setProperty("nacos.native.derby.experimental", "false");
            System.setProperty("nacos.native.options", optionsFile.toString());
            NacosNativeBuild.main(new String[] {output.toString(), application.toString(),
                temporary.resolve("unused.args").toString()});
            String options = Files.readString(output.resolve("options.args"));
            assertTrue(options.contains("# No experimental runtime class loading."));
            assertTrue(options.contains(additional));
            System.setProperty("nacos.native.options", "");
            NacosNativeBuild.main(new String[] {output.toString(), application.toString(),
                temporary.resolve("unused.args").toString()});
            processor.verify(() -> NacosApplicationAotProcessor.generate(eq(generated), any()),
                times(2));
            assertEquals("# No experimental runtime class loading.\n",
                Files.readString(output.resolve("options.args")));
        } finally {
            restoreProperty("nacos.native.classpath", previousClasspath);
            restoreProperty("nacos.native.derby.experimental", previousExperimental);
            restoreProperty("nacos.native.options", previousOptions);
        }
    }
    
    @Test
    void shouldAcceptAdditionalNativeImageSyntaxAndWarnOnExactMetadata() throws Exception {
        Path options = writeOptions("native options.args", String.join("\n",
            "# Comment and supported GraalVM options",
            "--exact-reachability-metadata",
            "-march=compatibility",
            "-J-Xmx10g",
            "--parallelism=4",
            "--initialize-at-run-time=io.netty,io.grpc",
            "--initialize-at-build-time=com.example.Build",
            "-H:IncludeResources=config/.*",
            "-H:+UnlockExperimentalVMOptions",
            "-H:ServiceLoaderFeatureExcludeServiceProviders=com.example.Provider") + "\n");
        NacosNativeBuild.AdditionalOptions loaded = NacosNativeBuild.loadAdditionalOptions(
            options);
        assertTrue(loaded.content.contains("--exact-reachability-metadata"));
        assertEquals(1, loaded.warnings.size());
        assertTrue(loaded.warnings.get(0).contains("--exact-reachability-metadata"));
        assertTrue(loaded.warnings.get(0).contains("diagnostic"));
        assertTrue(NacosNativeBuild.loadAdditionalOptions(
            writeOptions("plain.args", "-march=compatibility\n")).warnings.isEmpty());
    }
    
    @Test
    void shouldRejectMissingAndNonRegularAdditionalOptionsFiles() throws Exception {
        Path missing = temporary.resolve("missing options.args");
        IllegalArgumentException missingError = assertThrows(IllegalArgumentException.class,
            () -> NacosNativeBuild.loadAdditionalOptions(missing));
        assertTrue(missingError.getMessage().contains("does not exist"));
        assertTrue(missingError.getMessage().contains(missing.toString()));
        Path directory = Files.createDirectory(temporary.resolve("options directory"));
        IllegalArgumentException directoryError = assertThrows(IllegalArgumentException.class,
            () -> NacosNativeBuild.loadAdditionalOptions(directory));
        assertTrue(directoryError.getMessage().contains("regular file"));
    }
    
    @Test
    void shouldRejectMalformedAdditionalOptionsFiles() throws Exception {
        Path invalidUtf8 = temporary.resolve("invalid-utf8.args");
        Files.write(invalidUtf8, new byte[] {(byte) 0xC3, (byte) 0x28});
        IllegalArgumentException utf8Error = assertThrows(IllegalArgumentException.class,
            () -> NacosNativeBuild.loadAdditionalOptions(invalidUtf8));
        assertTrue(utf8Error.getMessage().contains("not valid UTF-8"));
        IllegalArgumentException nulError = assertThrows(IllegalArgumentException.class,
            () -> NacosNativeBuild.loadAdditionalOptions(
                writeOptions("nul.args", "-march=compatibility\0\n")));
        assertTrue(nulError.getMessage().contains("NUL"));
        IllegalArgumentException bomError = assertThrows(IllegalArgumentException.class,
            () -> NacosNativeBuild.loadAdditionalOptions(
                writeOptions("bom.args", "\uFEFF-march=compatibility\n")));
        assertTrue(bomError.getMessage().contains("BOM"));
    }
    
    static Stream<Arguments> ambiguousOptionsSyntax() {
        return Stream.of(
            Arguments.of("-march=\"compatibility", "quoting and escape sequences"),
            Arguments.of("'-march=compatibility'", "quoting and escape sequences"),
            Arguments.of("-H:IncludeResources=config/\\d+", "quoting and escape sequences"),
            Arguments.of("\"-march=compatibility\n--shared\"",
                "quoting and escape sequences"),
            Arguments.of("--initialize-at-run-time io.netty,io.grpc",
                "multiple arguments or values"),
            Arguments.of("--exclude-config jar pattern", "multiple arguments or values"),
            Arguments.of("-cp /tmp/classes", "multiple arguments or values"),
            Arguments.of("-p /x", "multiple arguments or values"),
            Arguments.of("-m java.base/x", "multiple arguments or values"),
            Arguments.of("-o out", "multiple arguments or values"),
            Arguments.of("-march=compatibility # inline", "inline comments"),
            Arguments.of("# native-image: recursive-argument-files\n-march=compatibility",
                "directives"),
            Arguments.of("# native-image: value-continuations\n-march=compatibility",
                "directives"));
    }
    
    @ParameterizedTest
    @MethodSource("ambiguousOptionsSyntax")
    void shouldRejectAmbiguousAdditionalOptionsSyntax(String content, String reason)
        throws Exception {
        Path options = writeOptions("ambiguous.args", content + "\n");
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
            () -> NacosNativeBuild.loadAdditionalOptions(options));
        assertTrue(error.getMessage().contains(reason));
    }
    
    @ParameterizedTest
    @ValueSource(strings = {"@other.args", "-march=compatibility\n@other.args"})
    void shouldRejectNestedArgumentFiles(String content) throws Exception {
        Path options = writeOptions("nested.args", content + "\n");
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
            () -> NacosNativeBuild.loadAdditionalOptions(options));
        assertTrue(error.getMessage().contains("nested argument files"));
    }
    
    @ParameterizedTest
    @ValueSource(strings = {"-cp", "--class-path=/x", "-p", "--module-path=/x",
        "--module=java.base/x", "-m", "-o", "--output=out", "-H:Name=nacos", "-H:Path=/tmp",
        "--shared", "-H:+SharedLibrary", "--dry-run", "--exclude-config", "--exclude-config=.*",
        "--print-options", "--print-options=json", "--no-fallback", "--fallback",
        "--main-class=com.example.Main", "-H:MainClass=com.example.Main", "-H:Class",
        "-H:Class=com.example.Main", "-H:Method=main", "-H:Module=java.base",
        "-H:ConfigurationFileDirectories=/tmp/meta",
        "-H:ReflectionConfigurationFiles=/tmp/x", "com.example.Main"})
    void shouldRejectConflictingAdditionalOptions(String content) throws Exception {
        Path options = writeOptions("conflict.args", content + "\n");
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
            () -> NacosNativeBuild.loadAdditionalOptions(options));
        assertTrue(error.getMessage().contains("Unsupported option in nacos.native.options file"));
    }
    
    @ParameterizedTest
    @CsvSource({"nacos.native.build.heap,-J-Xmx", "nacos.native.build.parallelism,--parallelism"})
    void shouldRejectRemovedLegacyBuildProperties(String key, String replacement) {
        String previous = System.getProperty(key);
        try {
            System.setProperty(key, "value");
            IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                NacosNativeBuild::rejectLegacyBuildProperties);
            assertTrue(error.getMessage().contains(key));
            assertTrue(error.getMessage().contains(replacement));
        } finally {
            restoreProperty(key, previous);
        }
    }
    
    @Test
    void shouldRejectRuntimeWithoutJavaCompiler() throws Exception {
        Path generated = temporary.resolve("aot");
        write(generated, "core/sources/example/Core.java", "package example; public class Core {}");
        try (MockedStatic<ToolProvider> provider = mockStatic(ToolProvider.class)) {
            IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> NacosNativeBuild.compileGeneratedSources(generated,
                    temporary.resolve("classes"), ""));
            assertTrue(error.getMessage().contains("A full JDK is required"));
            provider.verify(ToolProvider::getSystemJavaCompiler);
        }
    }
    
    @ParameterizedTest
    @CsvSource({"MERGED,derby,false,false", "SERVER,derby,false,false",
        "MERGED,derby,true,true", "CONSOLE,derby,false,true", "SERVER,mysql,false,true",
        "SERVER,postgresql,false,true", "SERVER,custom,false,true"})
    void shouldRequireExplicitExperimentalDerbyForServer(String deployment, String datasource,
        boolean experimental, boolean valid) {
        Properties manifest = new Properties();
        manifest.setProperty("deployment", deployment);
        manifest.setProperty("datasource", datasource);
        if (valid) {
            assertDoesNotThrow(() -> NacosNativeBuild.validateCapabilities(manifest, experimental));
        } else {
            assertThrows(IllegalArgumentException.class,
                () -> NacosNativeBuild.validateCapabilities(manifest, experimental));
        }
    }
    
    @ParameterizedTest
    @CsvSource({"Mac OS X,aarch64,macos-aarch64", "Linux,amd64,linux-x86_64",
        "Windows 11,amd64,windows-x86_64", "Linux,arm64,linux-aarch64",
        "Free BSD,sparcv9,free-bsd-sparcv9"})
    void shouldIdentifyBuildPlatform(String operatingSystem, String architecture, String expected) {
        assertEquals(expected, NacosNativeBuild.classifier(operatingSystem, architecture));
    }
    
    @Test
    void shouldQuoteRuntimeClasspathWithoutIncludingBuildTools() throws Exception {
        Path arguments = temporary.resolve("classpath.args");
        String classpath = "/build/classes:/plugins/custom plugin.jar";
        NacosNativeBuild.writeClasspath(arguments, classpath);
        assertEquals("-cp\n\"" + classpath + "\"\n", Files.readString(arguments));
        assertThrows(IllegalArgumentException.class,
            () -> NacosNativeBuild.writeClasspath(arguments, " "));
        assertThrows(IllegalArgumentException.class,
            () -> NacosNativeBuild.writeClasspath(arguments, null));
    }
    
    @Test
    void shouldLaunchJavaUsingGeneratedClasspathArgumentFile() throws Exception {
        Path generated = temporary.resolve("aot");
        write(generated, "core/sources/example/Main.java",
            "package example; public class Main { public static void main(String[] args) { "
                + "System.out.print(\"argument-file-ok\"); } }");
        Path classes = temporary.resolve("compiled classes");
        NacosNativeBuild.compileGeneratedSources(generated, classes, "");
        Path arguments = temporary.resolve("runtime args.txt");
        NacosNativeBuild.writeClasspath(arguments, classes.toString());
        String executable = File.separatorChar == '\\' ? "java.exe" : "java";
        Process process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin",
            executable).toString(), "@" + arguments, "example.Main")
            .redirectErrorStream(true).start();
        try {
            assertTrue(process.waitFor(15, TimeUnit.SECONDS));
            assertEquals(0, process.exitValue());
            assertEquals("argument-file-ok", new String(process.getInputStream().readAllBytes(),
                java.nio.charset.StandardCharsets.UTF_8));
        } finally {
            process.destroyForcibly();
        }
    }
    
    @Test
    void shouldRejectInvalidBuildArguments() {
        assertThrows(IllegalArgumentException.class, () -> NacosNativeBuild.main(new String[0]));
    }
    
    private Properties readProperties(Path path) throws Exception {
        Properties result = new Properties();
        try (InputStream input = Files.newInputStream(path)) {
            result.load(input);
        }
        return result;
    }
    
    private void restoreProperty(String key, String previous) {
        if (previous == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, previous);
        }
    }
    
    private Path writeOptions(String name, String content) throws Exception {
        Path file = temporary.resolve(name);
        Files.writeString(file, content);
        return file;
    }
    
    private void write(Path root, String relative, String content) throws Exception {
        Path file = root.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }
}
