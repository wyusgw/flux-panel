package com.admin.common.task;

import org.junit.jupiter.api.Test;

import java.time.LocalTime;
import java.time.ZonedDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ResetFlowBoundaryTest {

    @Test
    void catchesTheLatestDuePeriodWhenThePanelMissesTheResetMinute() {
        ZonedDateTime now = ZonedDateTime.parse("2026-04-03T13:30:00+08:00[Asia/Taipei]");
        assertEquals(now.withDayOfMonth(1).withHour(8).withMinute(15).toInstant().toEpochMilli(),
                ResetFlowAsync.latestDue(now, 1, LocalTime.of(8, 15)));
    }

    @Test
    void usesThePreviousMonthBeforeTheConfiguredHourAndClampsToMonthEnd() {
        ZonedDateTime now = ZonedDateTime.parse("2026-02-28T01:00:00+08:00[Asia/Taipei]");
        LocalTime clock = LocalTime.of(9, 0);
        assertEquals(ZonedDateTime.parse("2026-01-31T09:00:00+08:00[Asia/Taipei]").toInstant().toEpochMilli(),
                ResetFlowAsync.latestDue(now, 31, clock));
        assertEquals(now.withHour(9).toInstant().toEpochMilli(),
                ResetFlowAsync.latestDue(now.withHour(10), 31, clock));
    }
}
