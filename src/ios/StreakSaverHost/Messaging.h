#pragma once
#include <stdint.h>
typedef struct StreakSession StreakSession;
StreakSession *streak_open(const char *cookies);
const char *streak_directory(StreakSession *session);
const char *streak_prepare(StreakSession *session, const char *name, const char *peer, int32_t group, int64_t midnight);
const char *streak_send(StreakSession *session, const char *message);
void streak_close(StreakSession *session);
