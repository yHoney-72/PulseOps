package com.pulseops.brainservice.service;

import com.pulseops.brainservice.dto.DiagnosisResponse;
import com.pulseops.brainservice.dto.IncidentRequest;
import java.util.function.Supplier;

public class ReloadableDiagnosisAiClient implements DiagnosisAiClient {

    private final Supplier<DiagnosisAiClient> clientFactory;
    private volatile DiagnosisAiClient delegate;

    public ReloadableDiagnosisAiClient(Supplier<DiagnosisAiClient> clientFactory) {
        this.clientFactory = clientFactory;
        this.delegate = clientFactory.get();
    }

    public synchronized void reconfigure() {
        delegate = clientFactory.get();
    }

    @Override
    public DiagnosisResponse diagnose(IncidentRequest request) {
        return delegate.diagnose(request);
    }

    @Override
    public void verifyConnection() {
        delegate.verifyConnection();
    }
}
