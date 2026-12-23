import type { EvaluatedQuorum, RegionVote } from '../api/quorum.ts'
import { formatMoment } from '../incidents/format.ts'
import type { Run } from './regionRuns.ts'
import { listOf } from './verdict.ts'

export type RunsByRegion = ReadonlyMap<string, Run | null>

function sinceText(vote: RegionVote, run: Run | null | undefined, now: number): string {
  if (!run || run.status !== 'DOWN') return `since at least ${formatMoment(vote.checkedAt ?? '', now)}`
  const at = formatMoment(run.since, now)
  if (run.start === 'at-least') return `since at least ${at}`
  return run.start === 'after-gap' ? `since ${at}, its first result after a gap` : `since ${at}`
}

function failingText(quorum: EvaluatedQuorum, runs: RunsByRegion, now: number): string | null {
  const parts = quorum.votes
    .filter((vote) => vote.state === 'DOWN')
    .map((vote, i) => `${vote.region} ${i === 0 ? 'has failed ' : ''}${sinceText(vote, runs.get(vote.region), now)}`)
  return parts.length === 0 ? null : `${listOf(parts)}.`
}

function regionsWith(quorum: EvaluatedQuorum, wanted: (vote: RegionVote) => boolean): string[] {
  return quorum.votes.filter(wanted).map((vote) => vote.region)
}

function upText(quorum: EvaluatedQuorum): string | null {
  const regions = regionsWith(quorum, (vote) => vote.state === 'UP')
  if (regions.length === 0) return null
  if (regions.length === quorum.votes.length && regions.length > 1) {
    return regions.length === 2 ? 'Both regions see it up.' : `All ${regions.length} regions see it up.`
  }
  return `${listOf(regions)} ${regions.length === 1 ? 'sees' : 'see'} it up.`
}

function silentText(quorum: EvaluatedQuorum): string | null {
  const regions = regionsWith(quorum, (vote) => vote.state === 'STALE' || vote.state === 'NO_DATA')
  if (regions.length === 0) return null
  return `${listOf(regions)} ${regions.length === 1 ? "isn't" : "aren't"} reporting.`
}

function undecidedText(quorum: EvaluatedQuorum): string {
  const { upRegions, downRegions, requiredRegions } = quorum
  const total = quorum.votes.length
  const reporting = upRegions + downRegions
  return reporting < requiredRegions
    ? `Only ${reporting} of ${total} regions reported recently and it takes ${requiredRegions} to decide.`
    : `It takes ${requiredRegions} of ${total} regions to agree and neither side has that many.`
}

export function explain(
  quorum: EvaluatedQuorum,
  runs: RunsByRegion,
  reopenedAt: string | null = null,
  now = Date.now(),
): string {
  const { downRegions, requiredRegions, incident } = quorum
  const total = quorum.votes.length
  const failing = failingText(quorum, runs, now)
  const up = upText(quorum)
  const silent = silentText(quorum)
  const number = incident ? `Incident #${incident.id}` : 'The incident'
  const counted =
    total === 1
      ? "It's the only region, so the monitor counts as down."
      : `That's ${downRegions} of ${total} and it takes ${requiredRegions}, so it counts as down.`
  const opened = incident
    ? `${number} opened at ${formatMoment(incident.startedAt, now)}${reopenedAt ? ` and last reopened at ${formatMoment(reopenedAt, now)}` : ''}.`
    : 'An incident is open.'

  const sentences = ((): (string | null)[] => {
    switch (quorum.situation) {
      case 'PAUSED':
        return ["Checks are paused, so there's no verdict.", incident?.open ? `${number} is still open.` : null]
      case 'INCIDENT_OPEN':
        return quorum.verdict === 'DOWN'
          ? [failing, counted, opened, up, silent]
          : [undecidedText(quorum), failing, up, silent, opened, 'It stays open until most regions see the monitor up again.']
      case 'DOWN_INCIDENT_PENDING':
        return [failing, counted, "No incident is open yet, the next check opens one if it's still down.", up, silent]
      case 'DOWN_REOPEN_PENDING':
        return [failing, counted, `${number} resolved a short while ago, the next check reopens it if the monitor is still down.`, up, silent]
      case 'DOWN_SUPPRESSED_BY_MAINTENANCE':
        return [failing, counted, "It's in a maintenance window, so no incident opens.", up, silent]
      case 'UP_RESOLVE_PENDING':
        return [up, failing, silent, `${number} is still open, the next check resolves it if the monitor stays up.`]
      case 'NOT_ENOUGH_DATA':
        return [undecidedText(quorum), failing, up, silent]
      case 'UP':
        return downRegions === 0
          ? [up, silent]
          : [failing, `That's ${downRegions} of ${total} and it takes ${requiredRegions}, so it still counts as up.`, up, silent]
    }
  })()
  return sentences.filter((sentence) => sentence !== null).join(' ')
}
