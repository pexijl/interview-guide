package com.manbo.common.model;

import java.util.Map;
import java.util.Set;

public final class SessionStateMachine {

    private static final Map<Flow, Map<SessionStatus, Set<SessionStatus>>> EDGES = Map.of(
            Flow.TEXT, Map.of(
                    SessionStatus.CREATED, Set.of(SessionStatus.IN_PROGRESS),
                    SessionStatus.IN_PROGRESS, Set.of(SessionStatus.COMPLETED, SessionStatus.FAILED)),
            Flow.VOICE, Map.of(
                    SessionStatus.CREATED, Set.of(SessionStatus.IN_PROGRESS),
                    SessionStatus.IN_PROGRESS, Set.of(SessionStatus.PAUSED, SessionStatus.COMPLETED, SessionStatus.FAILED),
                    SessionStatus.PAUSED, Set.of(SessionStatus.IN_PROGRESS, SessionStatus.COMPLETED)),
            Flow.CHAT, Map.of(
                    SessionStatus.IN_PROGRESS, Set.of(SessionStatus.ARCHIVED),
                    SessionStatus.ARCHIVED, Set.of(SessionStatus.IN_PROGRESS))
    );

    public static boolean allows(Flow flow, SessionStatus from, SessionStatus to) {
        return EDGES.getOrDefault(flow, Map.of())
                .getOrDefault(from, Set.of())
                .contains(to);
    }

    public enum Flow {TEXT, VOICE, CHAT}
}
