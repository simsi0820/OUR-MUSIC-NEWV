package lyricsfetch.patch;

import java.util.*;
import static lyricsfetch.patch.SyncAwareMismatchGate.*;

public final class SyncAwareMismatchGateTest {
    private static int passed, failed;

    private static void test(String name, Runnable run) {
        try { run.run(); passed++; System.out.println("PASS "+name); }
        catch (Throwable t) { failed++; System.out.println("FAIL "+name+": "+t); }
    }
    private static void check(boolean cond) {
        if (!cond) throw new AssertionError("expected condition");
    }
    private static void expect(Decision expected, Evidence e) {
        Decision actual=reconsider(e).decision;
        if (actual!=expected) throw new AssertionError("expected "+expected+", got "+actual);
    }
    private static Evidence aligned() {
        Evidence e=new Evidence();
        e.previouslyRejectedForMismatch=true;
        e.timeline=Timeline.VALID;
        e.alignment=AudioAlignment.VERIFIED_MATCH;
        return e;
    }
    public static void main(String[] args) {
        test("NFKC and casefold", () -> check(identitySimilarity("ＡＢＣ","abc",null)==1));
        test("feat artist variant", () -> check(identitySimilarity("Artist (feat. Guest)","Artist",null)==1));
        test("ft suffix", () -> check(identitySimilarity("Artist ft. Guest","Artist",null)==1));
        test("edition and brackets", () -> check(identitySimilarity("Original [2025 Remastered]","Original (Live)",null)==1));
        test("OST edition", () -> check(identitySimilarity("Original (OST Part 2)","Original",null)==1));
        test("unrelated parenthesis not stripped", () -> check(!canonicalTitle("Song (Other)").equals(canonicalTitle("Song"))));
        test("KO/EN verified title alias", () -> {
            Map<String,String> aliases=new HashMap<>();
            aliases.put("별빛","starlight");
            check(identitySimilarity("별빛","Starlight (Live)",aliases)==1);
        });
        test("KO/EN unknown alias is unknown", () -> check(Double.isNaN(identitySimilarity("별빛","Starlight",null))));
        test("romanized lyric advisory unknown", () -> check(Double.isNaN(advisoryLyricSimilarity("푸른 하늘","pureun haneul"))));
        test("section tags ignored", () -> check(advisoryLyricSimilarity("[Chorus]\nalpha beta","alpha beta")==1));
        test("duration curve boundaries", () -> {
            check(durationPenalty(9)==0 && durationPenalty(10)==0);
            check(durationPenalty(11)>0 && durationPenalty(11)<durationPenalty(30));
            check(Math.abs(durationPenalty(30)-0.20)<1e-9);
            check(Math.abs(durationPenalty(60)-0.40)<1e-9);
            check(Math.abs(durationPenalty(120)-0.60)<1e-9);
            check(durationPenalty(-25)==durationPenalty(25) && durationPenalty(Double.NaN)==0);
        });
        test("valid monotonic bounds", () -> check(assessTimeline(new long[]{0,1000,1000,3000},3000)==Timeline.VALID));
        test("unordered timestamps", () -> check(assessTimeline(new long[]{1000,900},3000)==Timeline.UNRECOVERABLE));
        test("negative timestamp", () -> check(assessTimeline(new long[]{-1,1000},3000)==Timeline.UNRECOVERABLE));
        test("out of bounds timestamp", () -> check(assessTimeline(new long[]{0,4000},3000)==Timeline.UNRECOVERABLE));
        test("unknown audio duration", () -> check(assessTimeline(new long[]{1000},0)==Timeline.UNSYNCED));
        test("metadata conflict alone with verified alignment", () -> {
            Evidence e=aligned(); e.explicitIdentityConflict=true; expect(Decision.ACCEPT_ALIGNED,e);
        });
        test("low lyric similarity alone with verified alignment", () -> {
            Evidence e=aligned(); e.lyricSimilarity=0; expect(Decision.ACCEPT_ALIGNED,e);
        });
        test("duration variance with verified alignment", () -> {
            for (double d:new double[]{9,10,11,30,60,121}) { Evidence e=aligned(); e.durationDiffSec=d; expect(Decision.ACCEPT_ALIGNED,e); }
        });
        test("combined soft metadata variation with verified alignment", () -> {
            Evidence e=aligned(); e.titleScore=0; e.artistScore=0; e.lyricSimilarity=0; e.durationDiffSec=80; expect(Decision.ACCEPT_ALIGNED,e);
        });
        test("wrong song with valid timestamps and independent conflict", () -> {
            Evidence e=aligned(); e.alignment=AudioAlignment.UNKNOWN; e.explicitIdentityConflict=true;
            e.content=ContentEvidence.INDEPENDENT_CONTRADICTION; expect(Decision.EXCLUDE_MISMATCH,e);
        });
        test("wrong song with two low metadata scores and audio contradiction", () -> {
            Evidence e=aligned(); e.alignment=AudioAlignment.VERIFIED_CONTRADICTION; e.titleScore=0.1; e.artistScore=0.2;
            expect(Decision.EXCLUDE_MISMATCH,e);
        });
        test("one low score and audio contradiction only", () -> {
            Evidence e=aligned(); e.alignment=AudioAlignment.VERIFIED_CONTRADICTION; e.titleScore=0.1;
            expect(Decision.REVIEW,e);
        });
        test("plausible timestamps only are not audio verification", () -> {
            Evidence e=aligned(); e.alignment=AudioAlignment.UNKNOWN; expect(Decision.REVIEW,e);
        });
        test("conflicting verified evidence reviewed", () -> {
            Evidence e=aligned(); e.explicitIdentityConflict=true; e.content=ContentEvidence.INDEPENDENT_CONTRADICTION;
            expect(Decision.REVIEW,e);
        });
        test("invalid payload separated from wrong-song exclusion", () -> {
            for (Payload p:new Payload[]{Payload.HTML,Payload.EMPTY,Payload.CORRUPTED}) { Evidence e=aligned(); e.payload=p; expect(Decision.INVALID_INPUT,e); }
        });
        test("unrecoverable timestamp separate invalid input", () -> { Evidence e=aligned(); e.timeline=Timeline.UNRECOVERABLE; expect(Decision.INVALID_INPUT,e); });
        test("unchanged non-mismatch path", () -> { Evidence e=aligned(); e.previouslyRejectedForMismatch=false; expect(Decision.UNCHANGED,e); });
        test("unchanged unsynced path", () -> { Evidence e=aligned(); e.timeline=Timeline.UNSYNCED; expect(Decision.UNCHANGED,e); });
        test("manual pin always preserved", () -> { Evidence e=aligned(); e.manualPin=true; e.payload=Payload.EMPTY; expect(Decision.KEEP_PIN,e); });
        test("protected BIGBANG LRCLIB pin preserved", () -> { Evidence e=aligned(); e.protectedPinTrack=true; expect(Decision.KEEP_PIN,e); });
        test("selective cache invalidation", () -> {
            Set<String> impacted=new HashSet<>(Arrays.asList("affected","protected","manual"));
            Set<String> protectedKeys=Collections.singleton("protected");
            check(shouldInvalidate("affected",CacheKind.MISMATCH,1,impacted,protectedKeys));
            check(shouldInvalidate("affected",CacheKind.QUARANTINED,1,impacted,protectedKeys));
            check(!shouldInvalidate("protected",CacheKind.QUARANTINED,1,impacted,protectedKeys));
            check(!shouldInvalidate("manual",CacheKind.PINNED_MANUAL,1,impacted,protectedKeys));
            check(!shouldInvalidate("affected",CacheKind.HIT,1,impacted,protectedKeys));
            check(!shouldInvalidate("unrelated",CacheKind.MISMATCH,1,impacted,protectedKeys));
            check(!shouldInvalidate("affected",CacheKind.MISMATCH,POLICY_REVISION,impacted,protectedKeys));
            check(!shouldInvalidate("affected",CacheKind.MISMATCH,1,impacted,null));
        });
        System.out.printf("Tests: %d, passed: %d, failed: %d%n",passed+failed,passed,failed);
        if (failed!=0) System.exit(1);
    }
}
