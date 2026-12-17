/*
 * Copyright (C) 2021-2026 Michael Clarke
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Lesser General Public
 * License as published by the Free Software Foundation; either
 * version 3 of the License, or (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
 * Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with this program; if not, write to the Free Software Foundation,
 * Inc., 51 Franklin Street, Fifth Floor, Boston, MA  02110-1301, USA.
 *
 */
package com.github.mc1arke.sonarqube.plugin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.IllegalClassFormatException;
import java.lang.instrument.Instrumentation;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.Optional;

import javassist.*;
import org.apache.commons.io.IOUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.sonar.api.SonarRuntime;
import org.sonar.core.documentation.DocumentationLinkGenerator;
import org.sonar.core.platform.EditionProvider;
import org.sonar.core.platform.PlatformEditionProvider;
import org.sonar.db.DbClient;
import org.sonar.db.newcodeperiod.NewCodePeriodDao;
import org.sonar.server.almsettings.MultipleAlmFeature;
import org.sonar.server.component.ComponentFinder;
import org.sonar.server.feature.SonarQubeFeature;
import org.sonar.server.newcodeperiod.ws.SetAction;
import org.sonar.server.newcodeperiod.ws.UnsetAction;
import org.sonar.server.user.UserSession;

class CommunityBranchAgentTest {

    @Test
    void shouldThrowErrorIfAgentArgsNotValid() {
        Instrumentation instrumentation = mock();
        assertThatThrownBy(() -> CommunityBranchAgent.premain("badarg", instrumentation))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Invalid/missing agent argument");
    }

    @Test
    void shouldRedefinePluginBootstrapIsAvailableForWebLaunch() throws ReflectiveOperationException, IOException, IllegalClassFormatException {
        CustomClassloader classLoader = new CustomClassloader();
        Instrumentation instrumentation = mock();

        CommunityBranchAgent.premain("web", instrumentation);

        ArgumentCaptor<ClassFileTransformer> classFileTransformerArgumentCaptor = ArgumentCaptor.captor();
        verify(instrumentation).addTransformer(classFileTransformerArgumentCaptor.capture());
        verifyNoMoreInteractions(instrumentation);

        try (InputStream inputStream = CommunityBranchPluginBootstrap.class.getResourceAsStream(CommunityBranchPluginBootstrap.class.getSimpleName() + ".class")) {
            byte[] input = IOUtils.toByteArray(inputStream);
            byte[] result = classFileTransformerArgumentCaptor.getValue().transform(getClass().getClassLoader(), CommunityBranchPluginBootstrap.class.getName().replace('.', '/'), getClass(), getClass().getProtectionDomain(), input);

            Object instance = classLoader.loadClass(CommunityBranchPluginBootstrap.class.getName(), result).getConstructor().newInstance();

            Method isAvailable = instance.getClass().getDeclaredMethod("isAvailable");
            isAvailable.setAccessible(true);
            boolean available = (boolean) isAvailable.invoke(instance);
            assertThat(available).isTrue();
        }
    }

    @Test
    void shouldRedefineMultipleAlmFeatureClassForWebLaunch() throws ReflectiveOperationException, IOException, IllegalClassFormatException {
        CustomClassloader classLoader = new CustomClassloader();
        Instrumentation instrumentation = mock();

        CommunityBranchAgent.premain("web", instrumentation);

        ArgumentCaptor<ClassFileTransformer> classFileTransformerArgumentCaptor = ArgumentCaptor.captor();
        verify(instrumentation).addTransformer(classFileTransformerArgumentCaptor.capture());
        verifyNoMoreInteractions(instrumentation);

        try (InputStream inputStream = MultipleAlmFeature.class.getResourceAsStream(MultipleAlmFeature.class.getSimpleName() + ".class")) {
            byte[] input = IOUtils.toByteArray(inputStream);
            byte[] result = classFileTransformerArgumentCaptor.getValue().transform(classLoader, MultipleAlmFeature.class.getName().replace('.', '/'), getClass(), getClass().getProtectionDomain(), input);
            Class<SonarQubeFeature> redefined = (Class<SonarQubeFeature>) classLoader.loadClass(MultipleAlmFeature.class.getName(), result);

            SonarRuntime sonarRuntime = mock();

            SonarQubeFeature multipleAlmFeatureProvider = redefined.getConstructor(SonarRuntime.class).newInstance(sonarRuntime);
            assertThat(multipleAlmFeatureProvider.isAvailable()).isTrue();
        }
    }

    @Test
    void shouldRedefineSetActionClassForWebLaunch() throws ReflectiveOperationException, IOException, IllegalClassFormatException {
        CustomClassloader classLoader = new CustomClassloader();
        Instrumentation instrumentation = mock();
        DocumentationLinkGenerator documentationLinkGenerator = mock();

        CommunityBranchAgent.premain("web", instrumentation);

        ArgumentCaptor<ClassFileTransformer> classFileTransformerArgumentCaptor = ArgumentCaptor.captor();
        verify(instrumentation).addTransformer(classFileTransformerArgumentCaptor.capture());
        verifyNoMoreInteractions(instrumentation);

        try (InputStream inputStream = SetAction.class.getResourceAsStream(SetAction.class.getSimpleName() + ".class")) {
            byte[] input = IOUtils.toByteArray(inputStream);
            byte[] result = classFileTransformerArgumentCaptor.getValue().transform(classLoader, SetAction.class.getName().replace('.', '/'), getClass(), getClass().getProtectionDomain(), input);

            Class<?> setActionClass = classLoader.loadClass(SetAction.class.getName(), result);

            DbClient dbClient = mock();
            ComponentFinder componentFinder = mock();
            UserSession userSession = mock();
            PlatformEditionProvider platformEditionProvider = mock();
            NewCodePeriodDao newCodePeriodDao = mock();

            Object setAction = setActionClass.getConstructor(DbClient.class, UserSession.class, ComponentFinder.class, PlatformEditionProvider.class, NewCodePeriodDao.class, DocumentationLinkGenerator.class)
                    .newInstance(dbClient, userSession, componentFinder, platformEditionProvider, newCodePeriodDao, documentationLinkGenerator);

            Field editionProviderField = setActionClass.getDeclaredField("editionProvider");
            editionProviderField.setAccessible(true);
            assertThat(((EditionProvider) editionProviderField.get(setAction)).get()).isEqualTo(Optional.of(EditionProvider.Edition.DEVELOPER));
        }
    }

    @Test
    void shouldRedefinesUnsetActionClassForWebLaunch() throws IOException, IllegalClassFormatException, ReflectiveOperationException {
        CustomClassloader classLoader = new CustomClassloader();

        Instrumentation instrumentation = mock();
        CommunityBranchAgent.premain("web", instrumentation);
        DocumentationLinkGenerator documentationLinkGenerator = mock();

        ArgumentCaptor<ClassFileTransformer> classFileTransformerArgumentCaptor = ArgumentCaptor.captor();
        verify(instrumentation).addTransformer(classFileTransformerArgumentCaptor.capture());
        verifyNoMoreInteractions(instrumentation);

        try (InputStream inputStream = UnsetAction.class.getResourceAsStream(UnsetAction.class.getSimpleName() + ".class")) {
            byte[] input = IOUtils.toByteArray(inputStream);
            byte[] result = classFileTransformerArgumentCaptor.getValue().transform(classLoader, UnsetAction.class.getName().replace('.', '/'), getClass(), getClass().getProtectionDomain(), input);

            Class<?> unsetActionClass = classLoader.loadClass(UnsetAction.class.getName(), result);
            DbClient dbClient = mock();
            ComponentFinder componentFinder = mock();
            UserSession userSession = mock();
            PlatformEditionProvider platformEditionProvider = mock();
            NewCodePeriodDao newCodePeriodDao = mock();

            Object unsetAction = unsetActionClass.getConstructor(DbClient.class, UserSession.class, ComponentFinder.class, PlatformEditionProvider.class, NewCodePeriodDao.class, DocumentationLinkGenerator.class)
                    .newInstance(dbClient, userSession, componentFinder, platformEditionProvider, newCodePeriodDao, documentationLinkGenerator);

            Field editionProviderField = unsetActionClass.getDeclaredField("editionProvider");
            editionProviderField.setAccessible(true);
            assertThat(((EditionProvider) editionProviderField.get(unsetAction)).get()).isEqualTo(Optional.of(EditionProvider.Edition.DEVELOPER));
        }
    }

    @CsvSource({
            "web,com/github/mc1arke/Dummy",
            "web,",
            "ce,com/github/mc1arke/Dummy"
    })
    @ParameterizedTest
    void shouldSkipNonTargetClasses(String layer, String className) throws IllegalClassFormatException {
        Instrumentation instrumentation = mock();

        CommunityBranchAgent.premain(layer, instrumentation);

        ArgumentCaptor<ClassFileTransformer> classFileTransformerArgumentCaptor = ArgumentCaptor.captor();
        verify(instrumentation).addTransformer(classFileTransformerArgumentCaptor.capture());
        verifyNoMoreInteractions(instrumentation);

        byte[] input = {1, 2, 3, 4, 5, 6};
        byte[] result = classFileTransformerArgumentCaptor.getValue().transform(getClass().getClassLoader(), className, getClass(), getClass().getProtectionDomain(), input);
        assertThat(result).isNull();
    }

    @Test
    void shouldRedefineTargetClassesForCeLaunch() throws ReflectiveOperationException, IOException, IllegalClassFormatException {
        Instrumentation instrumentation = mock();

        CommunityBranchAgent.premain("ce", instrumentation);

        ArgumentCaptor<ClassFileTransformer> classFileTransformerArgumentCaptor = ArgumentCaptor.captor();
        verify(instrumentation).addTransformer(classFileTransformerArgumentCaptor.capture());
        verifyNoMoreInteractions(instrumentation);
        ClassFileTransformer transformer = classFileTransformerArgumentCaptor.getValue();

        try (InputStream inputStream = CommunityBranchPluginBootstrap.class.getResourceAsStream(CommunityBranchPluginBootstrap.class.getSimpleName() + ".class")) {
            byte[] input = IOUtils.toByteArray(inputStream);
            byte[] result = transformer.transform(getClass().getClassLoader(), CommunityBranchPluginBootstrap.class.getName().replace('.', '/'), getClass(), getClass().getProtectionDomain(), input);

            CustomClassloader classLoader = new CustomClassloader();

            Object instance = classLoader.loadClass(CommunityBranchPluginBootstrap.class.getName(), result).getConstructor().newInstance();

            Method isAvailable = instance.getClass().getDeclaredMethod("isAvailable");
            isAvailable.setAccessible(true);
            boolean available = (boolean) isAvailable.invoke(instance);
            assertThat(available).isTrue();
        }

        try (InputStream inputStream = PlatformEditionProvider.class.getResourceAsStream(PlatformEditionProvider.class.getSimpleName() + ".class")) {
            byte[] input = IOUtils.toByteArray(inputStream);
            byte[] result = transformer.transform(getClass().getClassLoader(), PlatformEditionProvider.class.getName().replace('.', '/'), getClass(), getClass().getProtectionDomain(), input);

            CustomClassloader classLoader = new CustomClassloader();

            Class<EditionProvider> redefined = (Class<EditionProvider>) classLoader.loadClass(PlatformEditionProvider.class.getName(), result);
            assertThat(redefined.getConstructor().newInstance().get()).contains(EditionProvider.Edition.DEVELOPER);
        }

        try (InputStream inputStream = MultipleAlmFeature.class.getResourceAsStream(MultipleAlmFeature.class.getSimpleName() + ".class")) {
            byte[] input = IOUtils.toByteArray(inputStream);
            byte[] result = transformer.transform(getClass().getClassLoader(), MultipleAlmFeature.class.getName().replace('.', '/'), getClass(), getClass().getProtectionDomain(), input);

            CustomClassloader classLoader = new CustomClassloader();

            SonarRuntime sonarRuntime = mock();

            Class<MultipleAlmFeature> redefined = (Class<MultipleAlmFeature>) classLoader.loadClass(MultipleAlmFeature.class.getName(), result);
            SonarQubeFeature multipleAlmFeatureProvider = redefined.getConstructor(SonarRuntime.class).newInstance(sonarRuntime);
            assertThat(multipleAlmFeatureProvider.isAvailable()).isTrue();
        }
    }

    @Test
    void shouldReturnNullIfTransformationFails() throws IllegalClassFormatException {
        Instrumentation instrumentation = mock();

        CommunityBranchAgent.premain("web", instrumentation);

        ArgumentCaptor<ClassFileTransformer> classFileTransformerArgumentCaptor = ArgumentCaptor.captor();
        verify(instrumentation).addTransformer(classFileTransformerArgumentCaptor.capture());

        byte[] invalidByteCode = {1, 2, 3, 4, 5, 6};
        byte[] result = classFileTransformerArgumentCaptor.getValue().transform(
                getClass().getClassLoader(),
                CommunityBranchPluginBootstrap.class.getName().replace('.', '/'),
                getClass(),
                getClass().getProtectionDomain(),
                invalidByteCode
        );

        assertThat(result).isNull();
    }

    @Test
    void shouldResolveDependenciesFromIsolatedClassLoader() throws ReflectiveOperationException, IOException, IllegalClassFormatException, CannotCompileException, NotFoundException {
        String baseClassName = "com.github.mc1arke.IsolatedBaseClass";
        String targetClassName = CommunityBranchPluginBootstrap.class.getName();

        ClassPool dependencyPool = new ClassPool(true);
        CtClass baseCtClass = dependencyPool.makeClass(baseClassName);
        baseCtClass.addMethod(CtNewMethod.make("protected boolean parentFlag() { return false; }", baseCtClass));
        byte[] baseClassBytes = baseCtClass.toBytecode();
        baseCtClass.detach();

        ClassPool targetPool = new ClassPool(true);
        targetPool.insertClassPath(new ByteArrayClassPath(baseClassName, baseClassBytes));
        CtClass targetCtClass = targetPool.makeClass(targetClassName, targetPool.get(baseClassName));
        targetCtClass.addMethod(CtNewMethod.make("private boolean isAvailable() { return parentFlag(); }", targetCtClass));
        byte[] targetBytes = targetCtClass.toBytecode();
        targetCtClass.detach();

        IsolatedClassloader isolatedClassLoader = new IsolatedClassloader(
                Map.of(baseClassName.replace('.', '/') + ".class", baseClassBytes)
        );

        Instrumentation instrumentation = mock();
        CommunityBranchAgent.premain("web", instrumentation);

        ArgumentCaptor<ClassFileTransformer> classFileTransformerArgumentCaptor = ArgumentCaptor.captor();
        verify(instrumentation).addTransformer(classFileTransformerArgumentCaptor.capture());

        byte[] transformedBytes = classFileTransformerArgumentCaptor.getValue().transform(
                isolatedClassLoader,
                targetClassName.replace('.', '/'),
                null,
                getClass().getProtectionDomain(),
                targetBytes
        );

        assertThat(transformedBytes).isNotNull();

        isolatedClassLoader.define(baseClassName, baseClassBytes);
        Class<?> redefinedTargetClass = isolatedClassLoader.define(targetClassName, transformedBytes);

        Object instance = redefinedTargetClass.getConstructor().newInstance();
        Method isAvailable = redefinedTargetClass.getDeclaredMethod("isAvailable");
        isAvailable.setAccessible(true);

        assertThat((boolean) isAvailable.invoke(instance)).isTrue();
    }

    private static class CustomClassloader extends ClassLoader {

        public Class<?> loadClass(String name, byte[] value) {
            return defineClass(name, value, 0, value.length);
        }

    }

    private static class IsolatedClassloader extends ClassLoader {

        private final Map<String, byte[]> resources;

        private IsolatedClassloader(Map<String, byte[]> resources) {
            super(ClassLoader.getPlatformClassLoader());
            this.resources = resources;
        }

        @Override
        public InputStream getResourceAsStream(String name) {
            byte[] bytes = resources.get(name);
            if (bytes != null) {
                return new ByteArrayInputStream(bytes);
            }
            return super.getResourceAsStream(name);
        }

        public Class<?> define(String name, byte[] bytecode) {
            return defineClass(name, bytecode, 0, bytecode.length);
        }

    }

}
