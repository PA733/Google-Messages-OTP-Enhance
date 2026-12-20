package com.ypemc.messagesotpenhance;

import java.util.ArrayList;
import java.util.List;

/**
 * The assistant waits synchronously for classification, but the two sides run on different
 * threads. Pair only live requests, using the opaque notification key on the assistant side
 * and the identity of the authenticated request's extras on the classifier side.
 */
final class AsiRequestGuard {
    private final List<Ticket> pending = new ArrayList<>();

    static final class Ticket {
        private final String key;
        private Object extras;
        private boolean cancelled;
        private boolean used;
        private int limit;

        private Ticket(String key) { this.key = key; }

        boolean hasRoom(int count) {
            return limit == -1 || count < limit;
        }
    }

    synchronized boolean hasPending() {
        for (Ticket ticket : pending) if (!ticket.cancelled && !ticket.used) return true;
        return false;
    }

    synchronized Ticket begin(String key, boolean allowed) {
        if (key == null || key.isEmpty() || key.length() > 1024) return null;
        Ticket next = new Ticket(key);
        next.cancelled = !allowed;
        for (Ticket ticket : pending) {
            if (ticket.key.equals(key)) {
                // Concurrent updates for one notification cannot be distinguished safely.
                ticket.cancelled = next.cancelled = true;
            }
        }
        pending.add(next);
        return next;
    }

    synchronized void authorize(String key, Object extras, String caller, List<String> hints,
                                int limit, boolean copyAllowed) {
        if (!AsiModel.PACKAGE.equals(caller) || extras == null
                || !eligible(hints, limit, copyAllowed)) return;
        for (Ticket ticket : pending) {
            if (ticket.cancelled || !ticket.key.equals(key)) continue;
            if (ticket.extras != null) {
                ticket.cancelled = true;
                return;
            }
            ticket.extras = extras;
            ticket.limit = limit;
            return;
        }
    }

    private static boolean eligible(List<String> hints, int limit, boolean copyAllowed) {
        return copyAllowed && hints != null && hints.size() == 1 && "notification".equals(hints.get(0))
                && (limit == -1 || limit > 0);
    }

    // ExtServices calls the platform session synchronously on the assistant's thread.
    // Require the exact ticket for that stack frame, not just a matching notification key.
    synchronized boolean claimLocal(Ticket ticket, String key, List<String> hints,
                                    int limit, boolean copyAllowed) {
        if (ticket == null || ticket.cancelled || ticket.used || ticket.extras != null
                || !pending.contains(ticket) || !ticket.key.equals(key)
                || !eligible(hints, limit, copyAllowed)) return false;
        ticket.used = true;
        ticket.limit = limit;
        return true;
    }

    synchronized Ticket claim(Object extras) {
        if (extras == null) return null;
        for (Ticket ticket : pending) {
            if (!ticket.cancelled && !ticket.used && ticket.extras == extras) {
                ticket.used = true;
                return ticket;
            }
        }
        return null;
    }

    synchronized boolean live(Ticket ticket) {
        return ticket != null && !ticket.cancelled && ticket.used;
    }

    synchronized void finish(Ticket ticket) {
        if (ticket == null) return;
        ticket.cancelled = true;
        ticket.extras = null;
        pending.remove(ticket);
    }
}
