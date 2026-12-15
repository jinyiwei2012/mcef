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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Typed fan-out registry for CEF handler events. Handlers of one type receive each event in
 * registration order, and a throwing handler is isolated so the remaining handlers still run.
 */
final class MCEFHandlerRegistry {
    private final Map<Class<?>, List<?>> handlersByType = new HashMap<>();

    <H> void add(Class<H> handlerType, H handler) {
        Objects.requireNonNull(handlerType, "handlerType");
        Objects.requireNonNull(handler, "handler");
        handlersOf(handlerType).add(handler);
    }

    <H> void dispatch(Class<H> handlerType, Consumer<H> event) {
        for (H handler : handlersOf(handlerType)) {
            try {
                event.accept(handler);
            } catch (VirtualMachineError | ThreadDeath fatal) {
                throw fatal;
            } catch (Throwable error) {
                logHandlerFailure(handlerType, handler, error);
            }
        }
    }

    /** Forwards a cancellable event and reports whether any handler consumed it. */
    <H> boolean dispatchCancellable(Class<H> handlerType, Predicate<H> event) {
        for (H handler : handlersOf(handlerType)) {
            try {
                if (event.test(handler)) {
                    return true;
                }
            } catch (VirtualMachineError | ThreadDeath fatal) {
                throw fatal;
            } catch (Throwable error) {
                logHandlerFailure(handlerType, handler, error);
            }
        }
        return false;
    }

    @SuppressWarnings("unchecked")
    private <H> List<H> handlersOf(Class<H> handlerType) {
        // Only add() writes to this map, so every value is a list of the keyed handler type.
        return (List<H>) handlersByType.computeIfAbsent(handlerType, type -> new ArrayList<>());
    }

    private static void logHandlerFailure(Class<?> handlerType, Object handler, Throwable error) {
        MCEF.getLogger().error("MCEF {} handler {} threw while handling an event",
                handlerType.getSimpleName(), handler.getClass().getName(), error);
    }
}
