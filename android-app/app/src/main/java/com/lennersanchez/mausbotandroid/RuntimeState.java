package com.lennersanchez.mausbotandroid;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

final class RuntimeState {
    enum Phase { IDLE, BOOTSTRAPPING, STARTING, READY, ERROR, STOPPED }

    static final class Snapshot {
        final Phase phase;
        final String detail;
        final Integer exitCode;
        final String logTail;

        Snapshot(Phase phase, String detail, Integer exitCode, String logTail) {
            this.phase = phase;
            this.detail = detail == null ? "" : detail;
            this.exitCode = exitCode;
            this.logTail = logTail == null ? "" : logTail;
        }

        String diagnostic() {
            StringBuilder out = new StringBuilder();
            out.append("Fase: ").append(phase.name()).append('\n');
            if (!detail.isEmpty()) {
                out.append("Detalle: ").append(detail).append('\n');
            }
            if (exitCode != null) {
                out.append("Exit code Node: ").append(exitCode).append('\n');
            }
            if (!logTail.isEmpty()) {
                out.append("\nÚltimas líneas del log:\n").append(logTail);
            }
            return out.toString().trim();
        }
    }

    interface Listener {
        void onState(Snapshot snapshot);
    }

    private static volatile Snapshot current =
            new Snapshot(Phase.IDLE, "", null, "");
    private static final List<Listener> LISTENERS = new CopyOnWriteArrayList<>();

    private RuntimeState() {}

    static void addListener(Listener listener) {
        LISTENERS.add(listener);
        listener.onState(current);
    }

    static void removeListener(Listener listener) {
        LISTENERS.remove(listener);
    }

    static void set(Phase phase, String detail) {
        set(phase, detail, current.exitCode, current.logTail);
    }

    static void set(Phase phase, String detail, Integer exitCode, String logTail) {
        current = new Snapshot(phase, detail, exitCode, logTail);
        for (Listener listener : LISTENERS) {
            listener.onState(current);
        }
    }

    static Snapshot snapshot() {
        return current;
    }
}
