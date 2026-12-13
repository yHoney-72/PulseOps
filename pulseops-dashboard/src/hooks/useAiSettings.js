import { useState } from 'react';

export function useAiSettings(apiClient, { isAdmin, setToast }) {
  const [aiConfiguration, setAiConfiguration] = useState(null);
  const [aiVerification, setAiVerification] = useState(null);
  const [aiVerifying, setAiVerifying] = useState(false);
  const [aiVerificationError, setAiVerificationError] = useState('');
  const [aiSettingsSaving, setAiSettingsSaving] = useState(false);
  const [aiSettingsError, setAiSettingsError] = useState('');
  const [aiSettingsForm, setAiSettingsForm] = useState(null);

  const verifyAiConfiguration = async () => {
    setAiVerifying(true);
    setAiVerification(null);
    setAiVerificationError('');
    try {
      const requestTimeoutMs = Math.min(
        2_147_483_647,
        Math.max(
          20_000,
          (aiConfiguration?.connectTimeoutMs ?? 10_000)
            + (aiConfiguration?.responseTimeoutMs ?? 90_000)
            + 5_000,
        ),
      );
      const result = await apiClient.verifyAiConfiguration(requestTimeoutMs);
      if (!result || typeof result.success !== 'boolean') {
        throw new Error('Brain Service returned an unexpected provider verification response.');
      }
      setAiVerification(result);
      if (!result.success) {
        setAiVerificationError(result.message || 'The configured AI provider could not be verified.');
      }
    } catch (error) {
      setAiVerificationError(
        error.name === 'AbortError'
          ? 'Provider verification timed out before Brain Service returned a result.'
          : error.message || 'Could not verify the configured AI provider.',
      );
    } finally {
      setAiVerifying(false);
    }
  };

  const saveAiConfiguration = async (event) => {
    event.preventDefault();
    if (!isAdmin || !aiSettingsForm) return;
    setAiSettingsSaving(true);
    setAiSettingsError('');
    try {
      const update = {
        enabled: aiSettingsForm.enabled,
        provider: aiSettingsForm.provider,
        model: aiSettingsForm.model,
        temperature: Number(aiSettingsForm.temperature),
        connectTimeoutMs: Number(aiSettingsForm.connectTimeoutMs),
        responseTimeoutMs: Number(aiSettingsForm.responseTimeoutMs),
        ...(aiSettingsForm.baseUrl.trim() ? { baseUrl: aiSettingsForm.baseUrl.trim() } : {}),
      };
      const result = await apiClient.updateAiConfiguration(update);
      setAiConfiguration(result);
      setAiSettingsForm((current) => ({ ...current, baseUrl: '' }));
      setToast('AI settings saved and applied without changing provider credentials.');
    } catch (error) {
      setAiSettingsError(error.message || 'Could not save AI settings.');
    } finally {
      setAiSettingsSaving(false);
    }
  };

  return {
    aiConfiguration,
    setAiConfiguration,
    aiVerification,
    aiVerifying,
    aiVerificationError,
    aiSettingsSaving,
    aiSettingsError,
    aiSettingsForm,
    setAiSettingsForm,
    verifyAiConfiguration,
    saveAiConfiguration,
  };
}
