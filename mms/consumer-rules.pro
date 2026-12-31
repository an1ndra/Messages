# Narrowed from a keep-everything rule for all of com.anindra.messages.mms.**,
# which defeated R8 shrinking for the whole PDU/SMIL layer. Verified at
# narrowing time: :mms declares no manifest components, has no Worker
# subclasses, and nothing in :mms or the app loads its classes by name
# (no Class.forName / class-name strings for mms classes). Everything not
# listed here is reached by direct calls from the entries below, so R8 keeps
# it as reachable code; shrink the rest freely.
#
# Kept by name as entry points / conservative transport surface:
# - Mms is the public facade the app module calls.
# - SystemMmsTransport is constructed by the app's MmsFacade and its
#   ACTION_SEND_SENT / transaction-id extras cross process/component borders.
# - PlatformMmsAccess, SmsManagerMmsPlatform and PlatformMmsPendingIntents
#   are the platform-facing transport implementations behind it.
-keep class com.anindra.messages.mms.Mms { *; }
-keep class com.anindra.messages.mms.transport.SystemMmsTransport { *; }
-keep class com.anindra.messages.mms.transport.PlatformMmsAccess { *; }
-keep class com.anindra.messages.mms.transport.SmsManagerMmsPlatform { *; }
-keep class com.anindra.messages.mms.transport.PlatformMmsPendingIntents { *; }

# WorkManager instantiates workers by the class name stored in its database,
# so any future worker added to :mms must keep its no-arg/constructor shape.
# Matches nothing today (there are no workers in :mms yet).
-keep class * extends androidx.work.ListenableWorker { <init>(...); }
