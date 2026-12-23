import { MONITOR_INCIDENTS, type Incident, type IncidentDetail } from '../api/incidents.ts'

export type MarkerKind = 'opened' | 'reopened' | 'resolved'
export type Marker = { incidentId: number; kind: MarkerKind; at: string; position: number }
export type Markers = { markers: Marker[]; complete: boolean }
export type Histories = ReadonlyMap<number, IncidentDetail | null>

type Moment = Omit<Marker, 'position'>

const KINDS: Partial<Record<IncidentDetail['events'][number]['kind'], MarkerKind>> = {
  OPENED: 'opened',
  REOPENED: 'reopened',
  RESOLVED: 'resolved',
}

export function overlaps(incident: Incident, from: number): boolean {
  return incident.resolvedAt === null || Date.parse(incident.resolvedAt) > from
}

function savedMoments(incident: Incident): Moment[] {
  const moments: Moment[] = [{ incidentId: incident.id, kind: 'opened', at: incident.startedAt }]
  if (incident.lastReopenedAt) moments.push({ incidentId: incident.id, kind: 'reopened', at: incident.lastReopenedAt })
  if (incident.resolvedAt) moments.push({ incidentId: incident.id, kind: 'resolved', at: incident.resolvedAt })
  return moments
}

function historyMoments({ id, lastReopenedAt }: Incident, { events }: IncidentDetail): Moment[] {
  const moments = events.flatMap((event): Moment[] => {
    const kind = KINDS[event.kind]
    return kind ? [{ incidentId: id, kind, at: event.at }] : []
  })
  const saved =
    lastReopenedAt === null ||
    moments.some(({ kind, at }) => kind === 'reopened' && Date.parse(at) === Date.parse(lastReopenedAt))
  return saved ? moments : [...moments, { incidentId: id, kind: 'reopened', at: lastReopenedAt }]
}

function mayMissTimes(incident: Incident, history: IncidentDetail | null | undefined, from: number): boolean {
  if (incident.lastReopenedAt !== null && Date.parse(incident.lastReopenedAt) <= from) return false
  if (!history || history.unrecordedReopens > 0) return true
  const { events, eventsOmitted } = history
  return eventsOmitted > 0 && (events.length === 0 || Date.parse(events[0].at) > from)
}

export function markersFor(incidents: Incident[], histories: Histories, from: number, to: number): Markers {
  let complete =
    incidents.length < MONITOR_INCIDENTS || incidents.some((incident) => Date.parse(incident.startedAt) <= from)
  const moments = incidents
    .filter((incident) => overlaps(incident, from))
    .flatMap((incident) => {
      if (incident.reopenCount === 0) return savedMoments(incident)
      const history = histories.get(incident.id)
      if (mayMissTimes(incident, history, from)) complete = false
      return history ? historyMoments(incident, history) : savedMoments(incident)
    })
  const markers = moments
    .map((moment) => ({ ...moment, position: (Date.parse(moment.at) - from) / (to - from) }))
    .filter(({ position }) => position > 0 && position <= 1)
    .sort((a, b) => a.position - b.position)
  return { markers, complete }
}

const LABEL_GAP = 8

export type LabelPlace = { level: number; left: number }

export function placeLabels(
  markers: Marker[],
  widths: number[],
  trackWidth: number,
  levels: number,
): (LabelPlace | null)[] {
  const ends = Array.from({ length: levels }, () => Number.NEGATIVE_INFINITY)
  return markers.map(({ position }, i) => {
    if (widths[i] > trackWidth) return null
    const left = Math.min(position * trackWidth, trackWidth - widths[i])
    const level = ends.findIndex((end) => end + LABEL_GAP <= left)
    if (level === -1) return null
    ends[level] = left + widths[i]
    return { level, left }
  })
}
