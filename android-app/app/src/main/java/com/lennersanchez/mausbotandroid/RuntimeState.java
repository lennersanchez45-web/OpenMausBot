package com.lennersanchez.mausbotandroid;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

final class RuntimeState {
    enum Phase { IDLE, BOOTSTRAPPING, STARTING, READY, ERROR, STOPPED }

    interface Listener {
        void onState(Phase phase, String detail);
    }

    private static volatile Phase phase = Phase.IDLE;
    private static volatile String detail = "";
    private static final List<Listener> LISTENERS = new CopyOnWriteArrayList<>();

    private RuntimeState() {}

    static void addListener(Listener listener) {
        LISTENERS.add(listener);
        listener.onState(phase, detail);
    }

    static void removeListener(Listener listener) {
        LISTENERS.remove(listener);
    }

    static void set(Phase next, String message) {
        phase = next;
        detail = message == null ? "" : message;
        for (Listener listener : LISTENERS) {
            listener.onState(phase, detail);
        }
    }

    static Phase phase() {
        return phase;
    }
}
