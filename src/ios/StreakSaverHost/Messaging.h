#pragma once
#include <stdint.h>
typedef struct StreakSession StreakSession;
StreakSession *streak_open(const char *cookies);
const char *streak_counts(StreakSession *session, const char *ids);
const char *streak_directory(StreakSession *session);
// mode: 0 strict, 1 read-only, 2 private send with possibly incomplete daily history.
// saved_dm is empty until an inbox lookup verifies membership. The optional
// 12th field is a login-bound conversation reference. Field 13 indicates
// whether history covered today's activity or confirmed both sides.
const char *streak_prepare(StreakSession *session, const char *name, const char *peer, int32_t group, int64_t midnight, int32_t mode, const char *saved_dm);
const char *streak_send(StreakSession *session, const char *message);
const char *streak_restore(StreakSession *session, int64_t peer, int64_t end);
void streak_close(StreakSession *session);
