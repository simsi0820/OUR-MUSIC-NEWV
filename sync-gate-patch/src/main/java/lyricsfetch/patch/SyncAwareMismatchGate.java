package lyricsfetch.patch;

import java.text.Normalizer;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Source-independent policy for reconsidering an existing track-mismatch result.
 * No network, database, playback, or pin mutations. The app adapter must provide
 * independently verified alignment/contradiction evidence, never infer it from
 * the presence of LRC timestamps or the score of a single text comparison.
 */
public final class SyncAwareMismatchGate {
    public static final int POLICY_REVISION = 2;
    public static final double STRONG_METADATA_CONFLICT = 0.25;

    public enum Payload { VALID, EMPTY, HTML, CORRUPTED }
    public enum Timeline { UNSYNCED, VALID, UNRECOVERABLE }
    public enum AudioAlignment { VERIFIED_MATCH, VERIFIED_CONTRADICTION, UNKNOWN }
    public enum ContentEvidence { INDEPENDENT_CONTRADICTION, UNKNOWN }
    public enum Decision { UNCHANGED, KEEP_PIN, ACCEPT_ALIGNED, REVIEW, EXCLUDE_MISMATCH, INVALID_INPUT }
    public enum CacheKind { HIT, MISMATCH, QUARANTINED, PINNED_MANUAL, OTHER }

    private static final Pattern FEAT_BRACKET =
        Pattern.compile("(?iu)\\s*[\\[(]\\s*(?:feat(?:uring)?|ft)\\.?\\s+[^\\])]*[\\])]");
    private static final Pattern FEAT_SUFFIX =
        Pattern.compile("(?iu)\\s+(?:feat(?:uring)?|ft)\\.?\\s+.+$");
    private static final String EDITION =
        "(?:(?:\\d{4}\\s+)?remaster(?:ed)?(?:\\s+\\d{4})?|live(?:\\s+(?:version|ver\\.?))?|acoustic(?:\\s+(?:version|ver\\.?))?|ost(?:\\s+part\\s+\\d+)?|(?:radio|album|single)\\s+(?:edit|version)|official\\s+(?:audio|video)|(?:version|ver\\.?))";
    private static final Pattern EDITION_BRACKET =
        Pattern.compile("(?iu)\\s*[\\[(]\\s*"+EDITION+"\\s*[\\])]");
    private static final Pattern EDITION_SUFFIX =
        Pattern.compile("(?iu)\\s+(?:[-–—:]\\s*)?"+EDITION+"\\s*$");
    private static final Pattern LABELS =
        Pattern.compile("(?imu)^\\s*\\[\\s*(?:verse(?:\\s+\\d+)?|chorus|bridge|intro|outro|refrain|instrumental)\\s*\\]\\s*$");
    private static final Pattern WORDS = Pattern.compile("[^\\p{L}\\p{N}]+");

    private SyncAwareMismatchGate() {}

    public static String canonicalTitle(String input) { return canonical(input); }
    public static String canonicalArtist(String input) { return canonical(input); }

    private static String fold(String value) {
        return value == null ? "" : Normalizer.normalize(value, Normalizer.Form.NFKC)
            .toLowerCase(Locale.ROOT).trim();
    }

    private static String canonical(String value) {
        String original = fold(value);
        String stripped = FEAT_BRACKET.matcher(original).replaceAll(" ");
        stripped = FEAT_SUFFIX.matcher(stripped).replaceFirst("");
        String before;
        do {
            before = stripped;
            stripped = EDITION_BRACKET.matcher(stripped).replaceAll(" ").trim();
            stripped = EDITION_SUFFIX.matcher(stripped).replaceFirst("").trim();
        } while (!before.equals(stripped));
        String key = WORDS.matcher(stripped).replaceAll("");
        return key.isEmpty() ? WORDS.matcher(original).replaceAll("") : key;
    }

    /**
     * Only explicit alias mappings verified by the catalog/owner are allowed.
     * Different scripts without a known alias are incomparable, not a conflict.
     */
    private static String aliasKey(String value, Map<String,String> aliases) {
        String key = canonical(value);
        if (key.isEmpty() || aliases == null) return key;
        String match = null;
        for (Map.Entry<String,String> entry : aliases.entrySet()) {
            if (!key.equals(canonical(entry.getKey()))) continue;
            String candidate = canonical(entry.getValue());
            if (candidate.isEmpty()) continue;
            // Treat ambiguous alias entries as unknown rather than relying on map order.
            if (match != null && !match.equals(candidate)) return key;
            match = candidate;
        }
        return match == null ? key : match;
    }

    private static Set<Character.UnicodeScript> scripts(String text) {
        Set<Character.UnicodeScript> out = EnumSet.noneOf(Character.UnicodeScript.class);
        text.codePoints().filter(Character::isLetter).forEach(cp -> {
            Character.UnicodeScript script = Character.UnicodeScript.of(cp);
            if (script != Character.UnicodeScript.COMMON && script != Character.UnicodeScript.INHERITED)
                out.add(script);
        });
        return out;
    }

    private static boolean comparableScripts(String a, String b) {
        Set<Character.UnicodeScript> sa = scripts(a), sb = scripts(b);
        return !sa.isEmpty() && !sb.isEmpty() && sa.equals(sb);
    }

    /** NaN means unknown, not zero. Similarity has no authority to reject alone. */
    public static double identitySimilarity(String a, String b, Map<String,String> aliases) {
        String x = aliasKey(a, aliases), y = aliasKey(b, aliases);
        if (x.isEmpty() || y.isEmpty()) return Double.NaN;
        if (x.equals(y)) return 1.0;
        if (!comparableScripts(x,y)) return Double.NaN;
        int[] p = x.codePoints().toArray(), q = y.codePoints().toArray();
        if (p.length > 256 || q.length > 256) return Double.NaN;
        int[] row = new int[q.length+1];
        for (int j=0; j<=q.length; j++) row[j]=j;
        for (int i=1; i<=p.length; i++) {
            int previous = row[0]; row[0]=i;
            for (int j=1; j<=q.length; j++) {
                int old = row[j];
                row[j] = Math.min(Math.min(row[j]+1, row[j-1]+1), previous+(p[i-1]==q[j-1]?0:1));
                previous=old;
            }
        }
        return 1.0 - ((double)row[q.length])/Math.max(p.length,q.length);
    }

    /** Advisory only: translation/romanization or absent content is unknown. */
    public static double advisoryLyricSimilarity(String a, String b) {
        String x=LABELS.matcher(fold(a)).replaceAll(" "), y=LABELS.matcher(fold(b)).replaceAll(" ");
        if (x.isEmpty() || y.isEmpty() || !comparableScripts(x,y)) return Double.NaN;
        if (x.length() > 65536 || y.length() > 65536) return Double.NaN;
        Set<String> p = new HashSet<>(Arrays.asList(WORDS.split(x)));
        Set<String> q = new HashSet<>(Arrays.asList(WORDS.split(y)));
        p.remove(""); q.remove("");
        if (p.isEmpty() || q.isEmpty()) return Double.NaN;
        Set<String> intersection = new HashSet<>(p); intersection.retainAll(q);
        Set<String> union = new HashSet<>(p); union.addAll(q);
        return ((double)intersection.size())/union.size();
    }

    /** Proposed soft curve: 0 to 10s neutral, up to 30s => .20, 60s => .40,
     * up to 120s => .60; larger differences capped. Unknown duration is neutral. */
    public static double durationPenalty(double durationDiffSec) {
        if (!Double.isFinite(durationDiffSec)) return 0.0;
        double d=Math.abs(durationDiffSec);
        if (d<=10) return 0.0;
        if (d<=30) return (d-10)*0.20/20;
        if (d<=60) return 0.20+(d-30)*0.20/30;
        return Math.min(0.60,0.40+(d-60)*0.20/60);
    }

    /**
     * Relative to last known audio duration. An otherwise unknown duration is
     * not proof of validity; the adapter must supply the playing-track duration.
     */
    public static Timeline assessTimeline(long[] startsMs, long durationMs) {
        if (startsMs==null || startsMs.length==0) return Timeline.UNSYNCED;
        if (durationMs<=0) return Timeline.UNSYNCED;
        long previous=-1;
        for (long t:startsMs) {
            if (t<0 || t>durationMs || t<previous) return Timeline.UNRECOVERABLE;
            previous=t;
        }
        return Timeline.VALID;
    }

    public static final class Evidence {
        public boolean previouslyRejectedForMismatch;
        public boolean protectedPinTrack;
        public boolean manualPin;
        public Payload payload = Payload.VALID;
        public Timeline timeline = Timeline.UNSYNCED;
        public AudioAlignment alignment = AudioAlignment.UNKNOWN;
        public ContentEvidence content = ContentEvidence.UNKNOWN;
        /** True only for independently verified conflicting track/artist IDs. */
        public boolean explicitIdentityConflict;
        public double titleScore = Double.NaN;
        public double artistScore = Double.NaN;
        public double lyricSimilarity = Double.NaN;
        public double durationDiffSec = Double.NaN;
    }

    public static final class Result {
        public final Decision decision;
        public final String reason;
        public final double durationPenalty;
        private Result(Decision decision, String reason, double durationPenalty) {
            this.decision=decision; this.reason=reason; this.durationPenalty=durationPenalty;
        }
    }

    public static Result reconsider(Evidence e) {
        Objects.requireNonNull(e, "evidence");
        // Pinned items bypass all changes, including payload handling and cache migration.
        if (e.protectedPinTrack || e.manualPin)
            return new Result(Decision.KEEP_PIN, "PRESERVE_PIN", 0.0);
        if (!e.previouslyRejectedForMismatch)
            return new Result(Decision.UNCHANGED, "OUT_OF_SCOPE", 0.0);
        double penalty=durationPenalty(e.durationDiffSec);
        if (e.payload!=Payload.VALID)
            return new Result(Decision.INVALID_INPUT, "INVALID_PAYLOAD", penalty);
        if (e.timeline==Timeline.UNSYNCED)
            return new Result(Decision.UNCHANGED, "OUT_OF_SCOPE_UNSYNCED", penalty);
        if (e.timeline==Timeline.UNRECOVERABLE)
            return new Result(Decision.INVALID_INPUT, "INVALID_TIMELINE", penalty);
        boolean strongMetadata = e.explicitIdentityConflict ||
            (Double.isFinite(e.titleScore) && e.titleScore>=0 &&
             e.titleScore<=STRONG_METADATA_CONFLICT &&
             Double.isFinite(e.artistScore) && e.artistScore>=0 &&
             e.artistScore<=STRONG_METADATA_CONFLICT);
        boolean independentContradiction =
            e.content==ContentEvidence.INDEPENDENT_CONTRADICTION ||
            e.alignment==AudioAlignment.VERIFIED_CONTRADICTION;
        if (e.alignment==AudioAlignment.VERIFIED_MATCH) {
            if (strongMetadata && independentContradiction)
                return new Result(Decision.REVIEW, "CONFLICTING_VERIFIED_EVIDENCE", penalty);
            return new Result(Decision.ACCEPT_ALIGNED, "VERIFIED_ALIGNMENT", penalty);
        }
        if (strongMetadata && independentContradiction)
            return new Result(Decision.EXCLUDE_MISMATCH, "MULTIPLE_INDEPENDENT_CONFLICTS", penalty);
        // Valid timestamps alone do not identify the song. Re-evaluate, never
        // turn this uncertain state into an automatic pass or negative cache.
        return new Result(Decision.REVIEW, "ADDITIONAL_ALIGNMENT_EVIDENCE_REQUIRED", penalty);
    }

    /** Caller must identify exact impacted keys and all protected pin keys.
     * No generic cache wipe; no DB writes happen here. */
    public static boolean shouldInvalidate(String key, CacheKind kind, int entryPolicyRevision,
                                           Set<String> affectedKeys, Set<String> protectedKeys) {
        if (key==null || kind==null || affectedKeys==null || protectedKeys==null) return false;
        if (kind==CacheKind.PINNED_MANUAL || protectedKeys.contains(key)) return false;
        return affectedKeys.contains(key) && entryPolicyRevision<POLICY_REVISION &&
            (kind==CacheKind.MISMATCH || kind==CacheKind.QUARANTINED);
    }
}
