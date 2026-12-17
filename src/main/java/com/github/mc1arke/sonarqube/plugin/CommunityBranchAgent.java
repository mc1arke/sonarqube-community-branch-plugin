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

import javassist.ByteArrayClassPath;
import javassist.CannotCompileException;
import javassist.ClassPool;
import javassist.CtClass;
import javassist.CtConstructor;
import javassist.CtMethod;
import javassist.LoaderClassPath;
import javassist.NotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.sonar.core.platform.EditionProvider;

import java.io.IOException;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.security.ProtectionDomain;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

public final class CommunityBranchAgent {

    private static final Logger LOGGER = LoggerFactory.getLogger(CommunityBranchAgent.class);

    private CommunityBranchAgent() {
        super();
    }

    public static void premain(String args, Instrumentation instrumentation) {
        LOGGER.info("Loading agent");

        Component component = Component.fromString(args).orElseThrow(() -> new IllegalArgumentException("Invalid/missing agent argument"));

        Map<String, Redefiner> redefiners = new HashMap<>();
        if (component == Component.CE) {
            redefiners.put("com/github/mc1arke/sonarqube/plugin/CommunityBranchPluginBootstrap", redefineIsAvailableFlag());
            redefiners.put("org/sonar/core/platform/PlatformEditionProvider", redefineOptionalEditionGetMethod());
            redefiners.put("org/sonar/server/almsettings/MultipleAlmFeature", redefineIsAvailableFlag());
        } else if (component == Component.WEB) {
            redefiners.put("com/github/mc1arke/sonarqube/plugin/CommunityBranchPluginBootstrap", redefineIsAvailableFlag());
            redefiners.put("org/sonar/server/almsettings/MultipleAlmFeature", redefineIsAvailableFlag());
            redefiners.put("org/sonar/server/newcodeperiod/ws/SetAction", redefineConstructorEditionProviderField(EditionProvider.Edition.DEVELOPER));
            redefiners.put("org/sonar/server/newcodeperiod/ws/UnsetAction", redefineConstructorEditionProviderField(EditionProvider.Edition.DEVELOPER));
        }

        instrumentation.addTransformer(new ClassFileTransformer() {
            @Override
            public byte[] transform(ClassLoader loader, String className, Class<?> classBeingRedefined,
                                    ProtectionDomain protectionDomain, byte[] byteCode) {
                if (className == null) {
                    return null;
                }

                Redefiner redefiner = redefiners.get(className);
                if (redefiner == null) {
                    return null;
                }

                LOGGER.debug("Transforming class {}", className);
                try {
                    ClassPool cp = new ClassPool(true);
                    if (loader != null) {
                        cp.appendClassPath(new LoaderClassPath(loader));
                    }
                    String targetClassName = className.replace('/', '.');
                    cp.insertClassPath(new ByteArrayClassPath(targetClassName, byteCode));

                    CtClass cc = cp.get(targetClassName);
                    redefiner.redefine(cc);

                    byte[] transformed = cc.toBytecode();
                    cc.detach();
                    return transformed;
                } catch (NotFoundException | CannotCompileException | IOException | RuntimeException e) {
                    LOGGER.error("Could not transform class {}, will use default class definition", className, e);
                    return null;
                }
            }
        });
    }


    private static Redefiner redefineOptionalEditionGetMethod() {
        return ctClass -> {
            CtMethod ctMethod = ctClass.getDeclaredMethod("get");
            ctMethod.setBody("return java.util.Optional.of(org.sonar.core.platform.EditionProvider.Edition.DEVELOPER);");
        };
    }

    private static Redefiner redefineIsAvailableFlag() {
        return ctClass -> {
            CtMethod ctMethod = ctClass.getDeclaredMethod("isAvailable");
            ctMethod.setBody("return true;");
        };
    }

    private static Redefiner redefineConstructorEditionProviderField(EditionProvider.Edition edition) {
        return ctClass -> {
            CtConstructor ctConstructor = ctClass.getDeclaredConstructors()[0];
            ctConstructor.insertAfter("this.editionProvider = new com.github.mc1arke.sonarqube.plugin.CommunityPlatformEditionProvider(org.sonar.core.platform.EditionProvider.Edition." + edition.name() + ");");
        };
    }

    private enum Component {
        CE, WEB;

        private static Optional<Component> fromString(String input) {
            return Arrays.stream(values()).filter(v -> v.name().toLowerCase(Locale.ENGLISH).equals(input)).findFirst();
        }
    }

    @FunctionalInterface
    private interface Redefiner {
        void redefine(CtClass ctClass) throws CannotCompileException, NotFoundException;
    }

}
