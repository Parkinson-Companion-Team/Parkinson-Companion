package com.susmita.parkicompanion.assessment;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

public final class TremorSignalAnalyzer {

    public static final int GAIT_STAGE = 4;
    private static final double LOW_TREMOR_HZ = 3.0;
    private static final double HIGH_TREMOR_HZ = 12.0;
    private static final double BUTTERWORTH_Q = Math.sqrt(0.5);

    private TremorSignalAnalyzer() {}

    public static Analysis analyze(List<Sample> samples, int stage, int accelerometerType,
                                   int gyroscopeType) {
        List<Sample> accelerometer = samplesFor(samples, stage, accelerometerType);
        List<Sample> gyroscope = samplesFor(samples, stage, gyroscopeType);
        ChannelFeatures acceleration = analyzeChannel(accelerometer);
        ChannelFeatures rotation = analyzeChannel(gyroscope);
        GaitFeatures gait = stage == GAIT_STAGE && acceleration != null
                ? analyzeGait(accelerometer) : null;
        return new Analysis(acceleration, rotation, gait);
    }

    private static List<Sample> samplesFor(List<Sample> samples, int stage, int sensorType) {
        List<Sample> channel = new ArrayList<>();
        for (Sample sample : samples) {
            if (sample.stage == stage && sample.sensorType == sensorType) {
                channel.add(sample);
            }
        }
        channel.sort(Comparator.comparingLong(sample -> sample.timestampNs));
        return channel;
    }

    private static ChannelFeatures analyzeChannel(List<Sample> samples) {
        if (samples.size() < 8) {
            return null;
        }

        double sampleRateHz = estimateSampleRate(samples);
        if (sampleRateHz < 25.0) {
            return new ChannelFeatures(samples.size(), sampleRateHz, false,
                    Double.NaN, Double.NaN, Double.NaN, Double.NaN);
        }

        double analysisRateHz = Math.min(100.0, sampleRateHz);
        double[][] axes = resample(samples, analysisRateHz);
        if (axes[0].length < 128) {
            return new ChannelFeatures(samples.size(), sampleRateHz, false,
                    Double.NaN, Double.NaN, Double.NaN, Double.NaN);
        }

        double[][] filtered = new double[3][];
        for (int axis = 0; axis < 3; axis++) {
            filtered[axis] = bandPass(axes[axis], analysisRateHz,
                    LOW_TREMOR_HZ, HIGH_TREMOR_HZ);
        }
        int trim = Math.min((int) analysisRateHz / 2, filtered[0].length / 4);
        double rms = rootMeanSquare(filtered, trim);
        PowerSpectrum spectrum = welch(filtered, analysisRateHz);
        int firstBin = (int) Math.ceil(LOW_TREMOR_HZ / spectrum.binWidthHz);
        int lastBin = Math.min(spectrum.power.length - 1,
                (int) Math.floor(HIGH_TREMOR_HZ / spectrum.binWidthHz));
        int peakBin = firstBin;
        double bandPower = 0.0;
        double peakPower = 0.0;
        for (int bin = firstBin; bin <= lastBin; bin++) {
            double power = spectrum.power[bin];
            bandPower += power;
            if (power > peakPower) {
                peakPower = power;
                peakBin = bin;
            }
        }

        double entropy = spectralEntropy(spectrum.power, firstBin, lastBin, bandPower);
        double dominantFrequencyHz = peakBin * spectrum.binWidthHz;
        return new ChannelFeatures(samples.size(), sampleRateHz, true,
                dominantFrequencyHz, peakPower, entropy, rms);
    }

    private static double estimateSampleRate(List<Sample> samples) {
        List<Long> intervals = new ArrayList<>();
        for (int i = 1; i < samples.size(); i++) {
            long delta = samples.get(i).timestampNs - samples.get(i - 1).timestampNs;
            if (delta > 0) {
                intervals.add(delta);
            }
        }
        if (intervals.isEmpty()) {
            return 0.0;
        }
        Collections.sort(intervals);
        long medianNs = intervals.get(intervals.size() / 2);
        return medianNs == 0 ? 0.0 : 1_000_000_000.0 / medianNs;
    }

    private static double[][] resample(List<Sample> samples, double sampleRateHz) {
        long startNs = samples.get(0).timestampNs;
        long endNs = samples.get(samples.size() - 1).timestampNs;
        long intervalNs = Math.round(1_000_000_000.0 / sampleRateHz);
        int count = (int) ((endNs - startNs) / intervalNs) + 1;
        double[][] result = new double[3][Math.max(0, count)];
        int right = 1;

        for (int index = 0; index < count; index++) {
            long timestamp = startNs + index * intervalNs;
            while (right < samples.size() - 1
                    && samples.get(right).timestampNs < timestamp) {
                right++;
            }
            Sample leftSample = samples.get(Math.max(0, right - 1));
            Sample rightSample = samples.get(right);
            long spanNs = rightSample.timestampNs - leftSample.timestampNs;
            double fraction = spanNs <= 0 ? 0.0
                    : Math.min(1.0, Math.max(0.0,
                    (timestamp - leftSample.timestampNs) / (double) spanNs));
            result[0][index] = interpolate(leftSample.x, rightSample.x, fraction);
            result[1][index] = interpolate(leftSample.y, rightSample.y, fraction);
            result[2][index] = interpolate(leftSample.z, rightSample.z, fraction);
        }
        return result;
    }

    private static double interpolate(double left, double right, double fraction) {
        return left + (right - left) * fraction;
    }

    private static double[] bandPass(double[] input, double sampleRateHz,
                                     double lowHz, double highHz) {
        double[] highPassed = filter(input, sampleRateHz, lowHz, BUTTERWORTH_Q, true);
        return filter(highPassed, sampleRateHz, highHz, BUTTERWORTH_Q, false);
    }

    private static double[] filter(double[] input, double sampleRateHz, double cutoffHz,
                                   double q, boolean highPass) {
        double omega = 2.0 * Math.PI * cutoffHz / sampleRateHz;
        double cosine = Math.cos(omega);
        double alpha = Math.sin(omega) / (2.0 * q);
        double a0 = 1.0 + alpha;
        double b0 = highPass ? (1.0 + cosine) / 2.0 : (1.0 - cosine) / 2.0;
        double b1 = highPass ? -(1.0 + cosine) : 1.0 - cosine;
        double b2 = b0;
        b0 /= a0;
        b1 /= a0;
        b2 /= a0;
        double a1 = -2.0 * cosine / a0;
        double a2 = (1.0 - alpha) / a0;

        double[] output = new double[input.length];
        double x1 = 0.0;
        double x2 = 0.0;
        double y1 = 0.0;
        double y2 = 0.0;
        for (int i = 0; i < input.length; i++) {
            double x0 = input[i];
            double y0 = b0 * x0 + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2;
            output[i] = y0;
            x2 = x1;
            x1 = x0;
            y2 = y1;
            y1 = y0;
        }
        return output;
    }

    private static double rootMeanSquare(double[][] axes, int trim) {
        int count = axes[0].length - trim;
        if (count <= 0) {
            return 0.0;
        }
        double sumSquares = 0.0;
        for (double[] axis : axes) {
            for (int i = trim; i < axis.length; i++) {
                sumSquares += axis[i] * axis[i];
            }
        }
        return Math.sqrt(sumSquares / (count * axes.length));
    }

    private static PowerSpectrum welch(double[][] axes, double sampleRateHz) {
        int segmentLength = 1;
        int available = axes[0].length;
        while (segmentLength * 2 <= Math.min(512, available)) {
            segmentLength *= 2;
        }
        int hop = Math.max(1, segmentLength / 2);
        int bins = segmentLength / 2 + 1;
        double[] aggregate = new double[bins];
        double windowEnergy = 0.0;
        double[] window = new double[segmentLength];
        for (int i = 0; i < segmentLength; i++) {
            window[i] = 0.5 - 0.5 * Math.cos(2.0 * Math.PI * i / (segmentLength - 1));
            windowEnergy += window[i] * window[i];
        }

        int segments = 0;
        for (int start = 0; start + segmentLength <= available; start += hop) {
            for (double[] axis : axes) {
                double mean = 0.0;
                for (int i = 0; i < segmentLength; i++) {
                    mean += axis[start + i];
                }
                mean /= segmentLength;

                double[] real = new double[segmentLength];
                double[] imaginary = new double[segmentLength];
                for (int i = 0; i < segmentLength; i++) {
                    real[i] = (axis[start + i] - mean) * window[i];
                }
                fft(real, imaginary);
                for (int bin = 0; bin < bins; bin++) {
                    aggregate[bin] += (real[bin] * real[bin]
                            + imaginary[bin] * imaginary[bin])
                            / (windowEnergy * sampleRateHz);
                }
            }
            segments++;
        }

        double divisor = Math.max(1, segments * axes.length);
        for (int bin = 0; bin < aggregate.length; bin++) {
            aggregate[bin] /= divisor;
            if (bin > 0 && bin < aggregate.length - 1) {
                aggregate[bin] *= 2.0;
            }
        }
        return new PowerSpectrum(aggregate, sampleRateHz / segmentLength);
    }

    private static void fft(double[] real, double[] imaginary) {
        int size = real.length;
        for (int i = 1, j = 0; i < size; i++) {
            int bit = size >> 1;
            while ((j & bit) != 0) {
                j ^= bit;
                bit >>= 1;
            }
            j ^= bit;
            if (i < j) {
                double swap = real[i];
                real[i] = real[j];
                real[j] = swap;
                swap = imaginary[i];
                imaginary[i] = imaginary[j];
                imaginary[j] = swap;
            }
        }

        for (int length = 2; length <= size; length <<= 1) {
            double angle = -2.0 * Math.PI / length;
            double rootReal = Math.cos(angle);
            double rootImaginary = Math.sin(angle);
            for (int start = 0; start < size; start += length) {
                double factorReal = 1.0;
                double factorImaginary = 0.0;
                for (int offset = 0; offset < length / 2; offset++) {
                    int even = start + offset;
                    int odd = even + length / 2;
                    double oddReal = real[odd] * factorReal - imaginary[odd] * factorImaginary;
                    double oddImaginary = real[odd] * factorImaginary
                            + imaginary[odd] * factorReal;
                    real[odd] = real[even] - oddReal;
                    imaginary[odd] = imaginary[even] - oddImaginary;
                    real[even] += oddReal;
                    imaginary[even] += oddImaginary;
                    double nextReal = factorReal * rootReal - factorImaginary * rootImaginary;
                    factorImaginary = factorReal * rootImaginary + factorImaginary * rootReal;
                    factorReal = nextReal;
                }
            }
        }
    }

    private static double spectralEntropy(double[] power, int firstBin, int lastBin,
                                          double totalPower) {
        if (totalPower <= 0.0 || firstBin > lastBin) {
            return 0.0;
        }
        double entropy = 0.0;
        for (int bin = firstBin; bin <= lastBin; bin++) {
            double probability = power[bin] / totalPower;
            if (probability > 0.0) {
                entropy -= probability * Math.log(probability);
            }
        }
        return entropy / Math.log(lastBin - firstBin + 1);
    }

    private static GaitFeatures analyzeGait(List<Sample> samples) {
        double sampleRateHz = estimateSampleRate(samples);
        if (sampleRateHz < 6.0) {
            return new GaitFeatures(0, Double.NaN, Double.NaN, Double.NaN);
        }
        double[][] axes = resample(samples, Math.min(100.0, sampleRateHz));
        int length = axes[0].length;
        if (length < 2) {
            return new GaitFeatures(0, Double.NaN, Double.NaN, Double.NaN);
        }

        double[] magnitude = new double[length];
        double mean = 0.0;
        for (int i = 0; i < length; i++) {
            magnitude[i] = Math.sqrt(axes[0][i] * axes[0][i]
                    + axes[1][i] * axes[1][i] + axes[2][i] * axes[2][i]);
            mean += magnitude[i];
        }
        mean /= length;
        double variance = 0.0;
        for (int i = 0; i < length; i++) {
            magnitude[i] -= mean;
            variance += magnitude[i] * magnitude[i];
        }
        double threshold = Math.max(0.35, Math.sqrt(variance / length) * 0.65);
        int steps = 0;
        int previousStep = -1;
        List<Integer> stepPeaks = new ArrayList<>();
        for (int i = 1; i < length - 1; i++) {
            boolean localPeak = magnitude[i] > magnitude[i - 1]
                    && magnitude[i] >= magnitude[i + 1] && magnitude[i] > threshold;
            boolean refractoryPassed = previousStep < 0
                    || (i - previousStep) / sampleRateHz >= 0.30;
            if (localPeak && refractoryPassed) {
                steps++;
                previousStep = i;
                stepPeaks.add(i);
            }
        }

        PowerSpectrum spectrum = welch(axes, Math.min(100.0, sampleRateHz));
        double lowBandPower = bandPower(spectrum, 0.5, 3.0);
        double highBandPower = bandPower(spectrum, 3.0, 8.0);
        double highToLowRatio = lowBandPower <= 0.0
                ? Double.NaN : highBandPower / lowBandPower;
        double cadenceStepsPerMinute = steps * 60.0 / (length / sampleRateHz);
        double stepIntervalVariation = stepIntervalVariation(stepPeaks, sampleRateHz);
        return new GaitFeatures(steps, cadenceStepsPerMinute,
                stepIntervalVariation, highToLowRatio);
    }

    private static double stepIntervalVariation(List<Integer> stepPeaks, double sampleRateHz) {
        if (stepPeaks.size() < 3) {
            return Double.NaN;
        }
        double meanInterval = 0.0;
        for (int i = 1; i < stepPeaks.size(); i++) {
            meanInterval += (stepPeaks.get(i) - stepPeaks.get(i - 1)) / sampleRateHz;
        }
        meanInterval /= stepPeaks.size() - 1;
        if (meanInterval <= 0.0) {
            return Double.NaN;
        }

        double variance = 0.0;
        for (int i = 1; i < stepPeaks.size(); i++) {
            double interval = (stepPeaks.get(i) - stepPeaks.get(i - 1)) / sampleRateHz;
            variance += Math.pow(interval - meanInterval, 2);
        }
        double standardDeviation = Math.sqrt(variance / (stepPeaks.size() - 1));
        return standardDeviation / meanInterval * 100.0;
    }

    private static double bandPower(PowerSpectrum spectrum, double lowHz, double highHz) {
        int first = Math.max(0, (int) Math.ceil(lowHz / spectrum.binWidthHz));
        int last = Math.min(spectrum.power.length - 1,
                (int) Math.floor(highHz / spectrum.binWidthHz));
        double sum = 0.0;
        for (int bin = first; bin <= last; bin++) {
            sum += spectrum.power[bin];
        }
        return sum;
    }

    public static final class Sample {
        final int stage;
        final int sensorType;
        final long timestampNs;
        final float x;
        final float y;
        final float z;

        public Sample(int stage, int sensorType, long timestampNs,
                      float x, float y, float z) {
            this.stage = stage;
            this.sensorType = sensorType;
            this.timestampNs = timestampNs;
            this.x = x;
            this.y = y;
            this.z = z;
        }
    }

    public static final class Analysis {
        public final ChannelFeatures accelerometer;
        public final ChannelFeatures gyroscope;
        public final GaitFeatures gait;

        Analysis(ChannelFeatures accelerometer, ChannelFeatures gyroscope,
                 GaitFeatures gait) {
            this.accelerometer = accelerometer;
            this.gyroscope = gyroscope;
            this.gait = gait;
        }

        public String summary() {
            StringBuilder result = new StringBuilder();
            result.append("Accel: ").append(channelSummary(accelerometer));
            result.append("\nGyro: ").append(channelSummary(gyroscope));
            if (gait != null) {
                result.append(String.format(Locale.getDefault(),
                        "\nWalk estimates: %d steps, %.1f steps/min, interval variation %s, 3-8/0.5-3 Hz band ratio (unvalidated) %s",
                        gait.stepCount, gait.cadenceStepsPerMinute,
                        Double.isNaN(gait.stepIntervalVariationPercent) ? "unavailable"
                                : String.format(Locale.getDefault(), "%.1f%%",
                                gait.stepIntervalVariationPercent),
                        Double.isNaN(gait.highToLowBandPowerRatio) ? "unavailable"
                                : String.format(Locale.getDefault(), "%.3f",
                                gait.highToLowBandPowerRatio)));
            }
            return result.toString();
        }

        private String channelSummary(ChannelFeatures channel) {
            if (channel == null) {
                return "not available";
            }
            if (!channel.available) {
                return String.format(Locale.getDefault(),
                        "insufficient sampling (%.1f Hz, %d samples)",
                        channel.sampleRateHz, channel.sampleCount);
            }
            return String.format(Locale.getDefault(),
                    "%.2f Hz peak; peak power %.4g; entropy %.3f; RMS %.4g; %.1f Hz; %d samples",
                    channel.dominantFrequencyHz, channel.peakPower,
                    channel.spectralEntropy, channel.rms, channel.sampleRateHz,
                    channel.sampleCount);
        }
    }

    public static final class ChannelFeatures {
        public final int sampleCount;
        public final double sampleRateHz;
        public final boolean available;
        public final double dominantFrequencyHz;
        public final double peakPower;
        public final double spectralEntropy;
        public final double rms;

        ChannelFeatures(int sampleCount, double sampleRateHz, boolean available,
                        double dominantFrequencyHz, double peakPower,
                        double spectralEntropy, double rms) {
            this.sampleCount = sampleCount;
            this.sampleRateHz = sampleRateHz;
            this.available = available;
            this.dominantFrequencyHz = dominantFrequencyHz;
            this.peakPower = peakPower;
            this.spectralEntropy = spectralEntropy;
            this.rms = rms;
        }
    }

    public static final class GaitFeatures {
        public final int stepCount;
        public final double cadenceStepsPerMinute;
        public final double stepIntervalVariationPercent;
        public final double highToLowBandPowerRatio;

        GaitFeatures(int stepCount, double cadenceStepsPerMinute,
                     double stepIntervalVariationPercent,
                     double highToLowBandPowerRatio) {
            this.stepCount = stepCount;
            this.cadenceStepsPerMinute = cadenceStepsPerMinute;
            this.stepIntervalVariationPercent = stepIntervalVariationPercent;
            this.highToLowBandPowerRatio = highToLowBandPowerRatio;
        }
    }

    private static final class PowerSpectrum {
        final double[] power;
        final double binWidthHz;

        PowerSpectrum(double[] power, double binWidthHz) {
            this.power = power;
            this.binWidthHz = binWidthHz;
        }
    }
}
