import { useCallback, useEffect, useRef, type DependencyList } from 'react'
import { useLive } from './context.ts'

export const REFRESH_MS = 30_000
export const LIVE_BACKSTOP_MS = 5 * 60_000
export const MIN_RELOAD_GAP_MS = 1_000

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
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [enabled, ...deps])

  useEffect(() => {
    interval.current = intervalMs
    rescheduleRef.current()
  }, [intervalMs])

  return useCallback(() => requestRef.current(), [])
}
