package com.cinemamod.mcef;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MCEFHandlerRegistryTest {
    @Test
    void dispatchesToHandlersInRegistrationOrder() {
        MCEFHandlerRegistry registry = new MCEFHandlerRegistry();
        List<String> events = new ArrayList<>();
        registry.add(Runnable.class, () -> events.add("first"));
        registry.add(Runnable.class, () -> events.add("second"));

        registry.dispatch(Runnable.class, Runnable::run);

        assertEquals(List.of("first", "second"), events);
    }

    @Test
    void isolatesThrowingHandlersAndKeepsDispatching() {
        MCEFHandlerRegistry registry = new MCEFHandlerRegistry();
        List<String> events = new ArrayList<>();
        registry.add(Runnable.class, () -> {
            events.add("throwing");
            throw new IllegalStateException("boom");
        });
        registry.add(Runnable.class, () -> events.add("after"));

        registry.dispatch(Runnable.class, Runnable::run);

        assertEquals(List.of("throwing", "after"), events);
    }

    @Test
    void isolatesErrorsThatAreNotFatalVmErrors() {
        MCEFHandlerRegistry registry = new MCEFHandlerRegistry();
        AtomicInteger calls = new AtomicInteger();
        registry.add(Runnable.class, () -> {
            throw new AssertionError("handler assertion");
        });
        registry.add(Runnable.class, calls::incrementAndGet);

        registry.dispatch(Runnable.class, Runnable::run);

        assertEquals(1, calls.get());
    }

    @Test
    void propagatesFatalVmErrorsInsteadOfSwallowingThem() {
        MCEFHandlerRegistry registry = new MCEFHandlerRegistry();
        registry.add(Runnable.class, () -> {
            throw new OutOfMemoryError("simulated");
        });

        assertThrows(OutOfMemoryError.class, () -> registry.dispatch(Runnable.class, Runnable::run));
    }

    @Test
    void cancellableEventsStopAtTheFirstConsumerAndSurviveEarlierFailures() {
        MCEFHandlerRegistry registry = new MCEFHandlerRegistry();
        List<String> events = new ArrayList<>();
        registry.add(TestHandler.class, event -> {
            events.add("throwing");
            throw new IllegalStateException("boom");
        });
        registry.add(TestHandler.class, event -> {
            events.add("consumer:" + event);
            return true;
        });
        registry.add(TestHandler.class, event -> {
            events.add("unreachable");
            return false;
        });

        boolean consumed = registry.dispatchCancellable(TestHandler.class, handler -> handler.handle("evt"));

        assertTrue(consumed);
        assertEquals(List.of("throwing", "consumer:evt"), events);
    }

    @Test
    void cancellableEventsReturnFalseWhenNoHandlerConsumesThem() {
        MCEFHandlerRegistry registry = new MCEFHandlerRegistry();
        AtomicInteger calls = new AtomicInteger();
        registry.add(TestHandler.class, event -> {
            calls.incrementAndGet();
            return false;
        });

        assertFalse(registry.dispatchCancellable(TestHandler.class, handler -> handler.handle("evt")));
        assertEquals(1, calls.get());
    }

    @FunctionalInterface
    private interface TestHandler {
        boolean handle(String event);
    }
}
