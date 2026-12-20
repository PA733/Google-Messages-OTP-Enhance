package com.ypemc.messagesotpenhance;

import static org.junit.Assert.*;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.junit.Test;

public final class AsiRequestGuardTest {
    private static final String KEY = "test-notification";
    private static final List<String> HINT = List.of("notification");
    private final AsiRequestGuard guard = new AsiRequestGuard();

    @Test public void localClassificationMustBelongToThisFrameAndCanOnlyRunOnce() {
        var first = guard.begin(KEY, true);
        var foreign = new AsiRequestGuard().begin(KEY, true);
        assertFalse(guard.claimLocal(null, KEY, HINT, 2, true));
        assertFalse(guard.claimLocal(foreign, KEY, HINT, 2, true));
        assertFalse(guard.claimLocal(first, "other", HINT, 2, true));
        assertFalse(guard.claimLocal(first, KEY, List.of("in_app"), 2, true));
        assertFalse(guard.claimLocal(first, KEY, HINT, 0, true));
        assertFalse(guard.claimLocal(first, KEY, HINT, 2, false));
        assertTrue(guard.claimLocal(first, KEY, HINT, 2, true));
        assertTrue(first.hasRoom(1));
        assertFalse(first.hasRoom(2));
        assertFalse(guard.claimLocal(first, KEY, HINT, 2, true));
        var update = guard.begin(KEY, false);
        assertFalse(guard.live(first));
        assertFalse(guard.claimLocal(update, KEY, HINT, 2, true));
        guard.finish(first);
        guard.finish(update);
        assertFalse(guard.hasPending());
    }

    @Test public void localAndBinderRequestsCannotConsumeEachOthersTickets() {
        var first = guard.begin(KEY, true);
        Object extras = new Object();
        guard.authorize(KEY, extras, AsiModel.PACKAGE, HINT, 1, true);
        assertFalse(guard.claimLocal(first, KEY, HINT, 2, true));
        assertSame(first, guard.claim(extras));
        guard.finish(first);
        var next = guard.begin(KEY, true);
        assertTrue(guard.claimLocal(next, KEY, HINT, -1, true));
        guard.authorize(KEY, extras, AsiModel.PACKAGE, HINT, 2, true);
        assertNull(guard.claim(extras));
        guard.finish(next);
    }

    @Test public void requireSourceAndCallerAndIdentityAcrossThreads() {
        Object extras = new String("metadata");
        guard.authorize(KEY, extras, AsiModel.PACKAGE, HINT, 2, true);
        assertNull(guard.claim(extras));
        var ticket = guard.begin(KEY, true);
        assertNull(guard.claim(extras));
        assertNull(guard.claim(null));
        CompletableFuture.runAsync(() ->
                guard.authorize(KEY, extras, AsiModel.PACKAGE, HINT, 2, true)).join();
        assertNull(guard.claim(new String("metadata")));
        assertSame(ticket, CompletableFuture.supplyAsync(() -> guard.claim(extras)).join());
        assertNull(guard.claim(extras));
        assertTrue(guard.live(ticket));
        assertTrue(ticket.hasRoom(1));
        assertFalse(ticket.hasRoom(2));
        guard.finish(ticket);
        assertFalse(guard.live(ticket));
        assertFalse(guard.hasPending());
    }

    @Test public void malformedOrForeignRequestsCannotAuthorize() {
        assertNull(guard.begin(null, true));
        assertNull(guard.begin("", true));
        assertNull(guard.begin("k".repeat(1025), true));
        guard.begin(KEY, true);
        Object extras = new Object();
        guard.authorize(KEY, extras, GrammarLocator.PACKAGE, HINT, 1, true);
        guard.authorize(KEY, extras, null, HINT, 1, true);
        guard.authorize(KEY, extras, AsiModel.PACKAGE, null, 1, true);
        guard.authorize(KEY, extras, AsiModel.PACKAGE, List.of("in_app"), 1, true);
        guard.authorize(KEY, extras, AsiModel.PACKAGE, List.of("notification","in_app"), 1, true);
        guard.authorize(KEY, extras, AsiModel.PACKAGE, HINT, 0, true);
        guard.authorize(KEY, extras, AsiModel.PACKAGE, HINT, -2, true);
        guard.authorize(KEY, extras, AsiModel.PACKAGE, HINT, 2, false);
        guard.authorize(null, extras, AsiModel.PACKAGE, HINT, 1, true);
        guard.authorize("different", extras, AsiModel.PACKAGE, HINT, 1, true);
        guard.authorize(KEY, null, AsiModel.PACKAGE, HINT, 1, true);
        assertNull(guard.claim(extras));
        guard.authorize(KEY, extras, AsiModel.PACKAGE, HINT, -1, true);
        assertTrue(guard.claim(extras).hasRoom(12));
    }

    @Test public void overlappingUpdatesForOneKeyCancelBothButNotOtherNotifications() {
        var first = guard.begin(KEY, true);
        var other = guard.begin("other", true);
        Object a = new Object(), b = new Object();
        guard.authorize(KEY, a, AsiModel.PACKAGE, HINT, 1, true);
        guard.authorize("other", b, AsiModel.PACKAGE, HINT, 1, true);
        var second = guard.begin(KEY, true);
        assertNull(guard.claim(a));
        guard.finish(first);
        guard.authorize(KEY, a, AsiModel.PACKAGE, HINT, 1, true);
        assertNull(guard.claim(a));
        assertSame(other, guard.claim(b));
        guard.finish(second);
        guard.finish(other);
        assertFalse(guard.hasPending());
    }

    @Test public void optOutDuringClassificationInvalidatesEarlierWork() {
        var first = guard.begin(KEY, true);
        Object a = new Object();
        guard.authorize(KEY, a, AsiModel.PACKAGE, HINT, 3, true);
        assertSame(first, guard.claim(a));
        var blocked = guard.begin(KEY, false);
        assertFalse(guard.live(first));
        assertFalse(guard.hasPending());
        guard.finish(first);
        var overlap = guard.begin(KEY, true);
        assertFalse(guard.hasPending());
        guard.finish(blocked);
        guard.finish(overlap);
        guard.begin(KEY, true);
        assertTrue(guard.hasPending());
    }

    @Test public void duplicateRequestsAndExpiredSessionsDoNotLeakAuthorization() {
        var first = guard.begin(KEY, true);
        Object a = new Object(), b = new Object();
        guard.authorize(KEY, a, AsiModel.PACKAGE, HINT, 1, true);
        guard.authorize(KEY, b, AsiModel.PACKAGE, HINT, 1, true);
        assertNull(guard.claim(a));
        assertNull(guard.claim(b));
        guard.finish(first);
        var next = guard.begin(KEY, true);
        guard.authorize(KEY, b, AsiModel.PACKAGE, HINT, 1, true);
        guard.finish(next);
        assertNull(guard.claim(b));
        guard.finish(null);
        assertFalse(guard.hasPending());
    }
}
