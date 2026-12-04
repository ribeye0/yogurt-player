# Yogurt ProGuard rules
# Add project specific ProGuard rules here.

# Keep Room entities
-keep class cc.onsei.yogurt.data.model.** { *; }

# Keep Media3 service
-keep class cc.onsei.yogurt.playback.PlaybackService { *; }
