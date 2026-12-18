package com.susmita.parkicompanion.assessment;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class TremorSignalAnalyzerTest {

    private static final int ACCELEROMETER = 1;
    private static final int GYROSCOPE = 4;
    private static final int RESTING_STAGE = 0;
    private static final int SAMPLE_RATE_HZ = 50;

    @Test
    public void findsDominantFrequencyInBand() {
        List<TremorSignalAnalyzer.Sample> samples = samples(
                RESTING_STAGE, 25, SAMPLE_RATE_HZ, 5.0);

        TremorSignalAnalyzer.Analysis analysis = TremorSignalAnalyzer.analyze(
                samples, RESTING_STAGE, ACCELEROMETER, GYROSCOPE);

        assertNotNull(analysis.accelerometer);
        assertTrue(analysis.accelerometer.available);
        assertEquals(5.0, analysis.accelerometer.dominantFrequencyHz, 0.25);
        assertTrue(analysis.accelerometer.spectralEntropy >= 0.0);
        assertTrue(analysis.accelerometer.spectralEntropy <= 1.0);
    }

    @Test
    public void reportsInsufficientSamplingRate() {
        List<TremorSignalAnalyzer.Sample> samples = samples(
                RESTING_STAGE, 10, 20, 5.0);

        TremorSignalAnalyzer.Analysis analysis = TremorSignalAnalyzer.analyze(
                samples, RESTING_STAGE, ACCELEROMETER, GYROSCOPE);

        assertNotNull(analysis.accelerometer);
        assertFalse(analysis.accelerometer.available);
    }

    @Test
    public void estimatesStepsFromWalkingSignal() {
        List<TremorSignalAnalyzer.Sample> samples = new ArrayList<>();
        int sampleCount = 25 * SAMPLE_RATE_HZ;
        for (int i = 0; i < sampleCount; i++) {
            double time = i / (double) SAMPLE_RATE_HZ;
            float vertical = (float) (9.81 + Math.sin(2.0 * Math.PI * 1.7 * time));
            samples.add(new TremorSignalAnalyzer.Sample(
                    TremorSignalAnalyzer.GAIT_STAGE, ACCELEROMETER,
                    i * 1_000_000_000L / SAMPLE_RATE_HZ, 0.0f, 0.0f, vertical));
        }

        TremorSignalAnalyzer.Analysis analysis = TremorSignalAnalyzer.analyze(
                samples, TremorSignalAnalyzer.GAIT_STAGE, ACCELEROMETER, GYROSCOPE);

        assertNotNull(analysis.gait);
        assertTrue(analysis.gait.stepCount > 20);
        assertTrue(analysis.gait.cadenceStepsPerMinute > 0.0);
    }

    private List<TremorSignalAnalyzer.Sample> samples(
            int stage, int durationSeconds, int sampleRateHz, double frequencyHz) {
        List<TremorSignalAnalyzer.Sample> samples = new ArrayList<>();
        int count = durationSeconds * sampleRateHz;
        for (int i = 0; i < count; i++) {
            double time = i / (double) sampleRateHz;
            float oscillation = (float) Math.sin(2.0 * Math.PI * frequencyHz * time);
            long timestamp = i * 1_000_000_000L / sampleRateHz;
            samples.add(new TremorSignalAnalyzer.Sample(stage, ACCELEROMETER, timestamp,
                    oscillation, 0.2f * oscillation, 9.81f));
            samples.add(new TremorSignalAnalyzer.Sample(stage, GYROSCOPE, timestamp,
                    0.3f * oscillation, 0.0f, 0.0f));
        }
        return samples;
    }
}
