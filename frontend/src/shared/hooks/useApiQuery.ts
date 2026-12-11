import { useCallback, useEffect, useState } from 'react'
import { api, toApiError } from '../api'
import type { ApiError } from '../api'

export function useApiQuery<T>(path: string | null, token?: string) {
  const [data, setData] = useState<T | null>(null)
  const [error, setError] = useState<ApiError | null>(null)
  const [loading, setLoading] = useState(Boolean(path))
  const [revision, setRevision] = useState(0)

  useEffect(() => {
    if (!path) {
      setData(null)
      setError(null)
      setLoading(false)
      return
    }

    const controller = new AbortController()
    setData(null)
    setError(null)
    setLoading(true)
    api<T>(path, { token, signal: controller.signal }).then(result => {
      if (!controller.signal.aborted) setData(result)
    }).catch(caught => {
      if (!controller.signal.aborted) setError(toApiError(caught, ''))
    }).finally(() => {
      if (!controller.signal.aborted) setLoading(false)
    })

    return () => controller.abort()
  }, [path, token, revision])

  const refetch = useCallback(() => setRevision(value => value + 1), [])
  return { data, setData, error, loading, refetch }
}
