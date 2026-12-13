import { useCallback, useEffect, useRef, useState } from 'react';

export function useHistoryFeeds(apiClient, connectionStatus) {
  const [metricHistory, setMetricHistory] = useState([]);
  const [metricHistoryService, setMetricHistoryService] = useState('');
  const [metricHistoryExpanded, setMetricHistoryExpanded] = useState(true);
  const [metricHistoryHasMore, setMetricHistoryHasMore] = useState(false);
  const [metricHistoryLoading, setMetricHistoryLoading] = useState(false);
  const [metricHistoryError, setMetricHistoryError] = useState('');

  const [actionHistory, setActionHistory] = useState([]);
  const [actionHistoryHasMore, setActionHistoryHasMore] = useState(false);
  const [actionHistoryLoading, setActionHistoryLoading] = useState(false);
  const [actionHistoryError, setActionHistoryError] = useState('');
  const [actionHistoryExpanded, setActionHistoryExpanded] = useState(true);

  const metricHistoryPageRef = useRef(0);
  const actionHistoryPageRef = useRef(0);

  const loadActionHistory = useCallback(async ({ append = false } = {}) => {
    setActionHistoryLoading(true);
    setActionHistoryError('');
    try {
      const page = append ? actionHistoryPageRef.current : 0;
      const entries = await apiClient.listActionHistory({ page, limit: 100 });
      if (!Array.isArray(entries)) throw new Error('Brain Service returned invalid action history.');
      setActionHistory((current) => (append ? [...current, ...entries] : entries));
      actionHistoryPageRef.current = page + 1;
      setActionHistoryHasMore(entries.length === 100);
    } catch (error) {
      setActionHistoryError(error.message || 'Could not load action history.');
    } finally {
      setActionHistoryLoading(false);
    }
  }, [apiClient]);

  const loadMetricHistory = useCallback(async (serviceName, { append = false } = {}) => {
    setMetricHistoryLoading(true);
    setMetricHistoryError('');
    try {
      const page = append ? metricHistoryPageRef.current : 0;
      const entries = await apiClient.listMetricHistory({ serviceName, page, limit: 100 });
      if (!Array.isArray(entries)) throw new Error('Brain Service returned invalid metric history.');
      setMetricHistory((current) => (append ? [...current, ...entries] : entries));
      metricHistoryPageRef.current = page + 1;
      setMetricHistoryHasMore(entries.length === 100);
    } catch (error) {
      setMetricHistoryError(error.message || 'Could not load metric history.');
    } finally {
      setMetricHistoryLoading(false);
    }
  }, [apiClient]);

  useEffect(() => {
    if (connectionStatus !== 'connected') return undefined;
    const timer = window.setTimeout(() => {
      void loadActionHistory();
    }, 0);
    return () => window.clearTimeout(timer);
  }, [connectionStatus, loadActionHistory]);

  return {
    metricHistory,
    metricHistoryService,
    setMetricHistoryService,
    metricHistoryExpanded,
    setMetricHistoryExpanded,
    metricHistoryHasMore,
    metricHistoryLoading,
    metricHistoryError,
    loadMetricHistory,
    actionHistory,
    actionHistoryHasMore,
    actionHistoryLoading,
    actionHistoryError,
    actionHistoryExpanded,
    setActionHistoryExpanded,
    loadActionHistory,
  };
}
