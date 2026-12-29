package com.phonei.app;
import java.util.*;
/** A session is intentionally memory-only. Device handoff is never evidence of success. */
final class WorkflowSession {
    final List<Command> steps;
    final String title;
    private int index=0;
    private boolean waiting=false,cancelled=false;
    WorkflowSession(String name,List<Command> commands){
        if(commands.size()<2||commands.size()>5)throw new IllegalArgumentException("Invalid routine");
        for(Command c:commands)if(!Command.reusable(c))throw new IllegalArgumentException("Unsafe routine action");
        title=name;steps=new ArrayList<>(commands);
    }
    Command next(){return done()||waiting?null:steps.get(index);}
    int ordinal(){return index+1;}
    int count(){return steps.size();}
    boolean awaiting(){return !done()&&waiting;}
    boolean done(){return cancelled||index>=steps.size();}
    boolean complete(){return !cancelled&&index>=steps.size();}
    boolean recordHandoff(Command reviewedStep, DeviceHandoff.Outcome outcome) {
        if (reviewedStep == null || next() != reviewedStep || outcome != DeviceHandoff.Outcome.OPENED) return false;
        waiting = true;
        return true;
    }
    boolean confirmResult(boolean ok){
        if(!awaiting())return false;
        if(!ok){cancel();return false;}
        waiting=false;index++;return true;
    }
    void cancel(){cancelled=true;waiting=false;}

    /** A local recovery marker, not a runnable session or a saved approval. */
    static final class Checkpoint {
        enum Phase { REVIEW_REQUIRED, OUTCOME_UNKNOWN }

        private static final String UUID_TEXT =
            "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";
        private static final java.util.regex.Pattern WIRE = java.util.regex.Pattern.compile(
            "1\\|(" + UUID_TEXT + ")\\|(" + UUID_TEXT + ")\\|([1-9][0-9]{0,18})\\|([1-5])\\|"
                + "(REVIEW_REQUIRED|OUTCOME_UNKNOWN)");
        private static final int MAX_WIRE_LENGTH = 120;

        final UUID runId;
        final UUID routeId;
        final long routeRevision;
        final int ordinal;
        final Phase phase;

        private Checkpoint(UUID runId, UUID routeId, long routeRevision, int ordinal, Phase phase) {
            this.runId = runId;
            this.routeId = routeId;
            this.routeRevision = routeRevision;
            this.ordinal = ordinal;
            this.phase = phase;
        }

        static Checkpoint awaitingReview(UUID runId, UUID routeId, long routeRevision, int ordinal) {
            if (!validId(runId) || !validId(routeId) || routeRevision < 1 || ordinal < 1 || ordinal > 5) {
                throw new IllegalArgumentException("Invalid routine checkpoint");
            }
            return new Checkpoint(runId, routeId, routeRevision, ordinal, Phase.REVIEW_REQUIRED);
        }

        /** Persist this marker before a handoff; it never authorizes or retries the handoff. */
        Checkpoint outcomeUnknown() {
            if (phase != Phase.REVIEW_REQUIRED) return null;
            return new Checkpoint(runId, routeId, routeRevision, ordinal, Phase.OUTCOME_UNKNOWN);
        }

        String encode() {
            return "1|" + runId + "|" + routeId + "|" + routeRevision + "|" + ordinal + "|" + phase.name();
        }

        /** Current route metadata must come from the validated local definition, not this record. */
        static Checkpoint restore(String encoded, UUID currentRouteId, long currentRevision, int stepCount) {
            if (encoded == null || encoded.length() > MAX_WIRE_LENGTH || !validId(currentRouteId)
                    || currentRevision < 1 || stepCount < 2 || stepCount > 5) return null;
            java.util.regex.Matcher fields = WIRE.matcher(encoded);
            if (!fields.matches()) return null;
            try {
                UUID runId = UUID.fromString(fields.group(1));
                UUID routeId = UUID.fromString(fields.group(2));
                long revision = Long.parseLong(fields.group(3));
                int ordinal = Integer.parseInt(fields.group(4));
                if (!validId(runId) || !routeId.equals(currentRouteId)
                        || revision != currentRevision || ordinal > stepCount) return null;
                return new Checkpoint(runId, routeId, revision, ordinal, Phase.valueOf(fields.group(5)));
            } catch (IllegalArgumentException malformed) {
                return null;
            }
        }

        private static boolean validId(UUID id) {
            return id != null && (id.getMostSignificantBits() != 0 || id.getLeastSignificantBits() != 0);
        }
    }
}
