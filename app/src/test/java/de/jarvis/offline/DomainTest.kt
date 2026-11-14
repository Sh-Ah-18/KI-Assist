package de.jarvis.offline
import de.jarvis.offline.domain.*
import java.time.*
import org.junit.Assert.*
import org.junit.Test

class DomainTest {
    private val now=Instant.parse("2026-01-01T12:00:00Z")
    private fun json(date: String="2026-01-02T17:00",zone: String="Europe/Berlin",repeat: String="none")="""{"action":"reminder","title":"Lernen","localDateTime":"$date","zone":"$zone","repeat":"$repeat"}"""
    @Test fun winterDateUsesBerlinOffset() { assertEquals(Instant.parse("2026-01-02T16:00:00Z"),ReminderAction.parse(json(),now).instant()) }
    @Test fun summerDateUsesDst() { assertEquals(Instant.parse("2026-07-02T15:00:00Z"),ReminderAction.parse(json("2026-07-02T17:00"),now).instant()) }
    @Test(expected=IllegalArgumentException::class) fun nonexistentDstTimeRejected() { ReminderAction.parse(json("2026-03-29T02:30"),now) }
    @Test(expected=IllegalArgumentException::class) fun ambiguousDstTimeRejected() { ReminderAction.parse(json("2026-10-25T02:30"),now) }
    @Test(expected=IllegalArgumentException::class) fun pastDateRejected() { ReminderAction.parse(json("2025-01-02T17:00"),now) }
    @Test(expected=IllegalArgumentException::class) fun unknownActionRejected() { ReminderAction.parse(json().replace("reminder","shell"),now) }
    @Test(expected=IllegalArgumentException::class) fun unknownFieldsRejected() { ReminderAction.parse(json().replace("\"title\"","\"command\":\"delete\",\"title\""),now) }
    @Test(expected=IllegalArgumentException::class) fun invalidRepeatRejected() { ReminderAction.parse(json(repeat="sometimes"),now) }
    @Test(expected=Exception::class) fun unknownZoneRejected() { ReminderAction.parse(json(zone="Invented/Zone"),now) }
    @Test(expected=IllegalArgumentException::class) fun emptyTitleRejected() { ReminderAction.parse(json().replace("Lernen",""),now) }
    @Test(expected=Exception::class) fun malformedJsonCannotExecute() { ReminderAction.parse("not json",now) }
    @Test fun dailyRecurrenceKeepsLocalTimeAcrossDst() {
        val zone=ZoneId.of("Europe/Berlin");val next=nextOccurrence(LocalDateTime.parse("2026-03-28T17:00"),zone,"daily",Instant.parse("2026-03-28T16:01:00Z"))!!
        assertEquals("2026-03-29T17:00",next.toString());assertEquals(Instant.parse("2026-03-29T15:00:00Z"),next.atZone(zone).toInstant())
    }
    @Test fun missedWeeklyRecurrencesAdvanceIntoFuture() {
        val next=nextOccurrence(LocalDateTime.parse("2026-01-02T17:00"),ZoneId.of("Europe/Berlin"),"weekly",Instant.parse("2026-01-25T12:00:00Z"))
        assertEquals("2026-01-30T17:00",next.toString())
    }
    @Test fun oneOffHasNoRecurrence() { assertNull(nextOccurrence(LocalDateTime.now(),ZoneId.of("UTC"),"none",now)) }
    @Test fun dstGapRecurrenceShiftsForwardExplicitly() {
        assertEquals("2026-03-29T03:30",nextOccurrence(LocalDateTime.parse("2026-03-28T02:30"),ZoneId.of("Europe/Berlin"),"daily",Instant.parse("2026-03-28T12:00:00Z")).toString())
    }
    @Test fun fullTextSearchEscapesOperatorsAndDeduplicates() { assertEquals("\"projekt\" OR \"lernen\"",searchQuery("Projekt: lernen lernen \"* OR !")) }
    @Test fun blankSearchProducesNoQuery() { assertEquals("",searchQuery("?! 1")) }
    @Test fun recallFailureResetsSchedule() { assertEquals(0 to 1L,reviewStage(4,false)) }
    @Test fun recallSuccessAdvancesSchedule() { assertEquals(3 to 7L,reviewStage(2,true)) }
    @Test fun recallIntervalIsBounded() { assertEquals(5 to 30L,reviewStage(5,true)) }
    @Test fun tomorrowGermanRequestResolvesLocally() {
        val now=ZonedDateTime.parse("2026-03-28T18:00:00+01:00[Europe/Berlin]")
        val action=germanReminder("Jarvis, erinnere mich morgen um 17 Uhr daran, Datenstrukturen zu lernen.",now)!!
        assertEquals("2026-03-29T17:00",action.local.toString())
        assertEquals(Instant.parse("2026-03-29T15:00:00Z"),action.instant())
        assertEquals("Datenstrukturen zu lernen.",action.title)
    }
    @Test fun vagueDatesNeverSchedule() {
        assertNull(germanReminder("Erinnere mich irgendwann nächste Woche ans Lernen",ZonedDateTime.now()))
    }
    @Test fun germanDateYearRollover() {
        val a=germanReminder("Erinnere mich morgen um 09:30 lernen",ZonedDateTime.parse("2026-12-31T18:00:00+01:00[Europe/Berlin]"))!!
        assertEquals("2027-01-01T09:30",a.local.toString())
    }
    @Test(expected=IllegalArgumentException::class) fun germanDstAmbiguityRejected() {
        germanReminder("Erinnere mich morgen um 02:30 lernen",ZonedDateTime.parse("2026-10-24T18:00:00+02:00[Europe/Berlin]"))
    }
}
