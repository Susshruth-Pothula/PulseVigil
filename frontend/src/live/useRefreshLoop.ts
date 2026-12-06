import { useCallback, useEffect, useRef, type DependencyList } from 'react'
import { useLive } from './context.ts'

// Without a live connection pages reload this long after the previous load finished.
export const REFRESH_MS = 30_000
// While live, events trigger reloads; this slower one only catches an event that got lost.
export const LIVE_BACKSTOP_MS = 5 * 60_000
// Reloads asked for by events start at least this far apart, so a burst of events is one reload.
export const MIN_RELOAD_GAP_MS = 1_000

/**
 * Runs `load` now and again after every interval, and returns `request` to ask for a reload soon.
 * Loads never overlap: a request during a load means exactly one more load once it's done.
 * Requests are grouped, at most one reload per MIN_RELOAD_GAP_MS.
 * Changing `deps` (or `enabled`) cancels a load in flight and starts over.
 */
export function useRefreshLoop(
  load: (signal: AbortSignal) => Promise<void>,
  deps: DependencyList,
  enabled = true,
): () => void {
  const { status } = useLive()
  const intervalMs = status === 'live' ? LIVE_BACKSTOP_MS : REFRESH_MS

  const latestLoad = useRef(load)
  const interval = useRef(intervalMs)
  const requestRef = useRef<() => void>(() => {})
  const rescheduleRef = useRef<() => void>(() => {})

  useEffect(() => {
    latestLoad.current = load
  })

  useEffect(() => {
    if (!enabled) return
    const controller = new AbortController()
    let timer: ReturnType<typeof setTimeout> | undefined
    // a request timer must not be pushed back by a change of interval
    let timerIsBackstop = false
    let running = false
    let pending = false
    let lastStart = Number.NEGATIVE_INFINITY
    let lastEnd = 0

    function schedule(ms: number, backstop: boolean) {
      clearTimeout(timer)
      timerIsBackstop = backstop
      timer = setTimeout(run, Math.max(0, ms))
    }

    async function run() {
      clearTimeout(timer)
      timer = undefined
      running = true
      pending = false
      lastStart = Date.now()
      try {
        await latestLoad.current(controller.signal)
      } catch {
        // pages show their own errors, the loop keeps going
      }
      running = false
      lastEnd = Date.now()
      if (controller.signal.aborted) return
      if (pending) {
        schedule(lastStart + MIN_RELOAD_GAP_MS - Date.now(), false)
      } else {
        schedule(interval.current, true)
      }
    }

    requestRef.current = () => {
      if (controller.signal.aborted) return
      if (running) {
        pending = true
      } else if (timer === undefined || timerIsBackstop) {
        schedule(lastStart + MIN_RELOAD_GAP_MS - Date.now(), false)
      }
      // otherwise a requested reload is already planned
    }

    rescheduleRef.current = () => {
      if (!running && timerIsBackstop && !controller.signal.aborted) {
        schedule(lastEnd + interval.current - Date.now(), true)
      }
    }

    run()
    return () => {
      controller.abort()
      clearTimeout(timer)
      requestRef.current = () => {}
      rescheduleRef.current = () => {}
    }
    // `deps` are the caller's, like useEffect's own
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [enabled, ...deps])

  // going offline shortens the wait to 30 s from the last load, becoming live lengthens it
  useEffect(() => {
    interval.current = intervalMs
    rescheduleRef.current()
  }, [intervalMs])

  return useCallback(() => requestRef.current(), [])
}
