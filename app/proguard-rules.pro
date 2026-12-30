# Keep source positions for Retrace and nested generic signatures for Gson 2.10.1.
-keepattributes SourceFile,LineNumberTable,Signature,InnerClasses,EnclosingMethod
-keep,allowoptimization,allowobfuscation class com.google.gson.reflect.TypeToken
-keep,allowoptimization,allowobfuscation class * extends com.google.gson.reflect.TypeToken

# Gson reflects unannotated fields and invokes default constructors when present.
# Limit this contract to the persisted graphs. Other methods remain eligible for R8.
-keep class com.thirks.iptv.AiActivity,
    com.thirks.iptv.AiBook,
    com.thirks.iptv.AiCached,
    com.thirks.iptv.AiExchange,
    com.thirks.iptv.AiHold,
    com.thirks.iptv.AiMeter,
    com.thirks.iptv.AiRates,
    com.thirks.iptv.AiReceipt,
    com.thirks.iptv.AiSlot,
    com.thirks.iptv.AlertState,
    com.thirks.iptv.Archive,
    com.thirks.iptv.CataloguePage,
    com.thirks.iptv.Channel,
    com.thirks.iptv.Comparison,
    com.thirks.iptv.Entry,
    com.thirks.iptv.EventBroadcast,
    com.thirks.iptv.FocusSelection,
    com.thirks.iptv.FeaturedLineup$Entry,
    com.thirks.iptv.FeaturedStandings$Snapshot,
    com.thirks.iptv.HiddenRelease,
    com.thirks.iptv.HomeArtworkCache$Entry,
    com.thirks.iptv.HomePin,
    com.thirks.iptv.LiveQuality$Result,
    com.thirks.iptv.MatchCentreData,
    com.thirks.iptv.Observation,
    com.thirks.iptv.PlayerReport,
    com.thirks.iptv.Profile,
    com.thirks.iptv.Prog,
    com.thirks.iptv.Rating,
    com.thirks.iptv.Ratings$CinematicArt,
    com.thirks.iptv.Ratings$TrendingTitle,
    com.thirks.iptv.Release,
    com.thirks.iptv.ReleaseBatch,
    com.thirks.iptv.ReleaseInfo,
    com.thirks.iptv.ReleaseOptions,
    com.thirks.iptv.ReleaseVisibility,
    com.thirks.iptv.Rule,
    com.thirks.iptv.SavedFocus,
    com.thirks.iptv.ScoreboardIncident,
    com.thirks.iptv.Seen,
    com.thirks.iptv.SportEvent,
    com.thirks.iptv.Sports$MatchDetails,
    com.thirks.iptv.Squad,
    com.thirks.iptv.SquadMember,
    com.thirks.iptv.StCat,
    com.thirks.iptv.StMeta,
    com.thirks.iptv.StVideo,
    com.thirks.iptv.Standing,
    com.thirks.iptv.State,
    com.thirks.iptv.Subscription,
    com.thirks.iptv.SyncBase,
    com.thirks.iptv.SyncItem,
    com.thirks.iptv.UfcBout,
    com.thirks.iptv.VideoArt,
    com.thirks.iptv.VideoOptions,
    com.thirks.iptv.WatchProgress,
    com.thirks.iptv.WhereToWatch$Availability,
    com.thirks.iptv.Xtream,
    com.thirks.iptv.YouTubeVideo {
    !static !transient <fields>;
    <init>();
}

# Enum constants are JSON strings, including keys in maps and the shared AI ledger.
-keep enum com.thirks.iptv.AiModel,
    com.thirks.iptv.AiTask,
    com.thirks.iptv.Part,
    com.thirks.iptv.ReleaseKind,
    com.thirks.iptv.VideoGroup {
    public static **[] values();
    public static ** valueOf(java.lang.String);
    public static final <fields>;
}

# Go exports Java_com_wireguard_android_backend_GoBackend_wg* by JNI name.
-keepclasseswithmembernames,includedescriptorclasses class com.wireguard.android.backend.GoBackend {
    native <methods>;
}
