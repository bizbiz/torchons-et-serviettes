"""Android notification channel ids, a contract shared with the app.

The app creates the channels at startup (android/.../notifications/NotificationChannels.kt)
under the very same ids; a push naming a channel the app does not know falls back to the
platform default. Change an id here AND there, word for word.
"""

REMINDERS_DAILY = "reminders_daily"
REMINDERS_OVERDUE = "reminders_overdue"
REMINDERS_TODAY = "reminders_today"
ACTIVITY_SOLO = "activity_solo"
ACTIVITY_WITH_ME = "activity_with_me"
ACTIVITY_WITHOUT_ME = "activity_without_me"
REQUESTS_ASSIGNED = "requests_assigned"
REQUESTS_REVOTE = "requests_revote"
REQUESTS_REVOTE_ANSWERED = "requests_revote_answered"

# Completion bucket (push.build_completion_notification) -> channel.
CHANNEL_FOR_BUCKET = {
    "solo": ACTIVITY_SOLO,
    "with_me": ACTIVITY_WITH_ME,
    "without_me": ACTIVITY_WITHOUT_ME,
}
