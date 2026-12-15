/*
 *     MCEF (Minecraft Chromium Embedded Framework)
 *     Copyright (C) 2023 CinemaMod Group
 *
 *     This library is free software; you can redistribute it and/or
 *     modify it under the terms of the GNU Lesser General Public
 *     License as published by the Free Software Foundation; either
 *     version 2.1 of the License, or (at your option) any later version.
 *
 *     This library is distributed in the hope that it will be useful,
 *     but WITHOUT ANY WARRANTY; without even the implied warranty of
 *     MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
 *     Lesser General Public License for more details.
 *
 *     You should have received a copy of the GNU Lesser General Public
 *     License along with this library; if not, write to the Free Software
 *     Foundation, Inc., 51 Franklin Street, Fifth Floor, Boston, MA  02110-1301
 *     USA
 */

package com.cinemamod.mcef;

import com.cinemamod.mcef.listeners.MCEFCursorChangeListener;
import com.cinemamod.mcef.listeners.MCEFInitListener;
import org.cef.CefApp;
import org.cef.CefClient;
import org.cef.browser.CefBrowser;
import org.cef.callback.CefDragData;
import org.cef.misc.CefCursorType;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Locks the MCEF surface that third-party mods link against.
 *
 * <p>Two groups are covered on purpose:
 * <ul>
 *   <li><b>WebDisplays 2.0.2 binary contract</b> — it was compiled against these classes and
 *       descriptors: it subclasses {@code MCEFBrowser}, calls its input/renderer methods, and
 *       reads {@code MCEFRenderer.getTextureID()} as a Minecraft GL texture. Any change here
 *       breaks an unmodified WebDisplays jar.</li>
 *   <li><b>MCEF mod-facing API</b> — {@code createBrowser}, {@code getApp}, {@code getClient} and
 *       friends are what other mods call at compile time; they are kept stable for the same
 *       reason, not because WebDisplays links them.</li>
 * </ul>
 *
 * <p>Descriptors are necessary but not sufficient: a method can keep its descriptor and still be
 * broken. Behaviour is covered by the other tests in this package.
 *
 * <p>The test deliberately does not assert the current {@code MCEFBrowser} superclass: the desktop
 * JCEF/OSR inheritance is an implementation detail, while the Android variant may provide a
 * different implementation behind the same public descriptors.
 */
class MCEFPublicApiContractTest {
    @Test
    void browserKeepsConstructorAndRendererContract() throws Exception {
        assertPublicClass(MCEFBrowser.class);
        assertFalse(Modifier.isFinal(MCEFBrowser.class.getModifiers()),
                "MCEFBrowser must stay subclassable; WebDisplays extends it");
        assertFalse(Modifier.isAbstract(MCEFBrowser.class.getModifiers()),
                "WebDisplays instantiates its MCEFBrowser subclass; an abstract method would throw "
                        + "AbstractMethodError at runtime");

        Constructor<MCEFBrowser> constructor = MCEFBrowser.class.getDeclaredConstructor(
                MCEFClient.class, String.class, boolean.class);
        assertTrue(Modifier.isPublic(constructor.getModifiers()),
                "WebDisplays links MCEFBrowser(MCEFClient, String, boolean)");

        assertMethod(MCEFBrowser.class, "getRenderer", MCEFRenderer.class);
        assertMethod(MCEFBrowser.class, "getCursorChangeListener", MCEFCursorChangeListener.class);
        assertMethod(MCEFBrowser.class, "getDragContext", MCEFDragContext.class);
    }

    @Test
    void rendererExposesStableTextureId() throws Exception {
        assertPublicClass(MCEFRenderer.class);

        assertMethod(MCEFRenderer.class, "getTextureID", int.class);
        assertMethod(MCEFRenderer.class, "isTransparent", boolean.class);
        assertMethod(MCEFRenderer.class, "initialize", void.class);
    }

    @Test
    void browserInputMethodsKeepTheirDescriptors() throws Exception {
        assertMethod(MCEFBrowser.class, "sendKeyPress", void.class, int.class, long.class, int.class);
        assertMethod(MCEFBrowser.class, "sendKeyRelease", void.class, int.class, long.class, int.class);
        assertMethod(MCEFBrowser.class, "sendKeyTyped", void.class, char.class, int.class);
        assertMethod(MCEFBrowser.class, "sendMouseMove", void.class, int.class, int.class);
        assertMethod(MCEFBrowser.class, "sendMousePress", void.class, int.class, int.class, int.class);
        assertMethod(MCEFBrowser.class, "sendMouseRelease", void.class, int.class, int.class, int.class);
        assertMethod(MCEFBrowser.class, "sendMouseWheel", void.class,
                int.class, int.class, double.class, int.class);
        assertMethod(MCEFBrowser.class, "resize", void.class, int.class, int.class);
        assertMethod(MCEFBrowser.class, "setCursor", void.class, CefCursorType.class);
        assertMethod(MCEFBrowser.class, "setCursorChangeListener", void.class, MCEFCursorChangeListener.class);
        assertMethod(MCEFBrowser.class, "useBrowserControls", MCEFBrowser.class, boolean.class);
        assertMethod(MCEFBrowser.class, "usingBrowserControls", boolean.class);
        assertMethod(MCEFBrowser.class, "startDragging", void.class,
                CefDragData.class, int.class, int.class, int.class);
        assertMethod(MCEFBrowser.class, "finishDragging", void.class, int.class, int.class);
        assertMethod(MCEFBrowser.class, "cancelDrag", void.class);
        assertMethod(MCEFBrowser.class, "close", void.class);
    }

    @Test
    void inheritedNavigationAndScriptMethodsRemainInstanceMethods() throws Exception {
        assertMethod(MCEFBrowser.class, "loadURL", void.class, String.class);
        assertMethod(MCEFBrowser.class, "getURL", String.class);
        assertMethod(MCEFBrowser.class, "executeJavaScript", void.class, String.class, String.class, int.class);
        assertMethod(MCEFBrowser.class, "setFocus", void.class, boolean.class);
        assertMethod(MCEFBrowser.class, "close", void.class, boolean.class);
        assertMethod(MCEFBrowser.class, "createImmediately", void.class);
    }

    @Test
    void browserStaysAssignableToCefBrowser() {
        assertTrue(CefBrowser.class.isAssignableFrom(MCEFBrowser.class),
                "WebDisplays stores MCEFBrowser as CefBrowser and casts back to MCEFBrowser");
    }

    @Test
    void facadeKeepsBrowserFactoryAndHandlerTypes() throws Exception {
        assertStaticMethod(MCEF.class, "createBrowser", MCEFBrowser.class, String.class, boolean.class);
        assertStaticMethod(MCEF.class, "createBrowser", MCEFBrowser.class,
                String.class, boolean.class, int.class, int.class);
        assertStaticMethod(MCEF.class, "getBrowserFromPool", MCEFBrowser.class,
                String.class, boolean.class, boolean.class, Object.class);
        assertStaticMethod(MCEF.class, "releaseBrowserToPool", void.class, MCEFBrowser.class, Object.class);
        assertStaticMethod(MCEF.class, "getApp", MCEFApp.class);
        assertStaticMethod(MCEF.class, "getClient", MCEFClient.class);
        assertStaticMethod(MCEF.class, "scheduleForInit", void.class, MCEFInitListener.class);
        assertStaticMethod(MCEF.class, "isInitialized", boolean.class);
        assertStaticMethod(MCEF.class, "pumpMessageLoop", void.class);
        assertStaticMethod(MCEF.class, "shutdown", void.class);

        assertMethod(MCEFApp.class, "getHandle", CefApp.class);
        assertMethod(MCEFClient.class, "getHandle", CefClient.class);
    }

    @Test
    void clientKeepsGenericHandlerRegistration() throws Exception {
        assertMethod(MCEFClient.class, "addHandler", void.class, Class.class, Object.class);
        assertMethod(MCEFClient.class, "addLoadHandler", void.class, org.cef.handler.CefLoadHandler.class);
        assertMethod(MCEFClient.class, "addDisplayHandler", void.class, org.cef.handler.CefDisplayHandler.class);
        assertMethod(MCEFClient.class, "addContextMenuHandler", void.class,
                org.cef.handler.CefContextMenuHandler.class);
        assertMethod(MCEFClient.class, "addAudioHandler", void.class, org.cef.handler.CefAudioHandler.class);
    }

    private static void assertPublicClass(Class<?> type) {
        assertTrue(Modifier.isPublic(type.getModifiers()), type.getName() + " must stay public");
    }

    private static void assertMethod(Class<?> owner, String name, Class<?> returnType, Class<?>... parameters)
            throws NoSuchMethodException {
        assertInvocation(owner, name, returnType, false, parameters);
    }

    private static void assertStaticMethod(Class<?> owner, String name, Class<?> returnType, Class<?>... parameters)
            throws NoSuchMethodException {
        assertInvocation(owner, name, returnType, true, parameters);
    }

    private static void assertInvocation(Class<?> owner, String name, Class<?> returnType,
                                         boolean isStatic, Class<?>... parameters) throws NoSuchMethodException {
        // The symbolic owner must be visible to external mods too, not just the member.
        assertPublicClass(owner);
        // getMethod itself enforces public visibility and accepts inherited compatible members.
        Method method = owner.getMethod(name, parameters);
        String description = descriptor(owner.getSimpleName(), method);
        assertEquals(returnType, method.getReturnType(), description);
        assertEquals(isStatic, Modifier.isStatic(method.getModifiers()),
                description + " changed its instance/static invocation type");
        assertFalse(Modifier.isAbstract(method.getModifiers()), description + " must have an implementation");
    }

    @Test
    void contractRejectsWrongInvocationTypeAndMissingImplementation() {
        assertThrows(AssertionError.class,
                () -> assertMethod(InvocationFixture.class, "staticMember", int.class));
        assertThrows(AssertionError.class,
                () -> assertStaticMethod(InvocationFixture.class, "instanceMember", int.class));
        assertThrows(AssertionError.class,
                () -> assertMethod(InvocationFixture.class, "abstractMember", int.class));
        assertThrows(NoSuchMethodException.class,
                () -> assertMethod(InvocationFixture.class, "hiddenMember", int.class));
        assertThrows(AssertionError.class,
                () -> assertMethod(HiddenOwnerFixture.class, "visibleMember", int.class));
    }

    static class HiddenOwnerFixture {
        public int visibleMember() { return 0; }
    }

    public abstract static class InvocationFixture {
        public static int staticMember() { return 0; }
        public int instanceMember() { return 0; }
        public abstract int abstractMember();
        protected int hiddenMember() { return 0; }
    }

    private static String descriptor(String owner, Method method) {
        String parameters = Arrays.stream(method.getParameterTypes())
                .map(Class::getTypeName)
                .collect(Collectors.joining(", "));
        return owner + "." + method.getName() + "(" + parameters + "):" + method.getReturnType().getTypeName();
    }
}
