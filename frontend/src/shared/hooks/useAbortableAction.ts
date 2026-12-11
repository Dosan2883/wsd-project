import { useCallback, useEffect, useRef } from 'react'

export function useAbortableAction() {
  const active = useRef<AbortController | null>(null)

  const start = useCallback(() => {
    if (active.current && !active.current.signal.aborted) return null
    const controller = new AbortController()
    active.current = controller
    return controller
  }, [])

  const finish = useCallback((controller: AbortController) => {
    if (active.current === controller) active.current = null
  }, [])

  const cancel = useCallback(() => {
    active.current?.abort()
    active.current = null
  }, [])

  useEffect(() => cancel, [cancel])
  return { current: active, start, finish, cancel }
}
