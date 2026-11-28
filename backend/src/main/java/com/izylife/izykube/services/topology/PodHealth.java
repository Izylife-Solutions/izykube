/*
 * IzyKube
 * Copyright (c) 2026-present Izylife Solutions s.r.l.
 * Author: Giuseppe Cassata
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License,
 * or (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 */

package com.izylife.izykube.services.topology;

import io.fabric8.kubernetes.api.model.ContainerStatus;
import io.fabric8.kubernetes.api.model.Pod;
import io.fabric8.kubernetes.api.model.PodCondition;
import io.fabric8.kubernetes.api.model.PodStatus;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Health helpers shared by the topology builder and the explorer service.
 */
public final class PodHealth {

    private static final Set<String> FAILURE_REASONS = Set.of(
            "CrashLoopBackOff",
            "ErrImagePull",
            "ImagePullBackOff",
            "InvalidImageName",
            "CreateContainerConfigError",
            "CreateContainerError",
            "RunContainerError",
            "ContainerCannotRun",
            "OOMKilled",
            "Error"
    );

    private PodHealth() {
    }

    public static boolean isReady(Pod pod) {
        return conditions(pod).stream()
                .anyMatch(c -> "Ready".equalsIgnoreCase(c.getType()) && "True".equalsIgnoreCase(c.getStatus()));
    }

    /**
     * Activity indicator: the pod is terminating, or still starting (not ready yet, not finished,
     * and not failing: a failing pod is reported as unhealthy instead).
     */
    public static boolean isTransitioning(Pod pod) {
        if (pod.getMetadata() != null && pod.getMetadata().getDeletionTimestamp() != null) {
            return true;
        }
        String phase = phase(pod);
        boolean finished = "Succeeded".equalsIgnoreCase(phase) || "Failed".equalsIgnoreCase(phase);
        return !finished && !isReady(pod) && failureReason(pod).isEmpty();
    }

    public static String phase(Pod pod) {
        return Optional.ofNullable(pod.getStatus()).map(PodStatus::getPhase).orElse("Unknown");
    }

    public static List<ContainerStatus> allContainerStatuses(Pod pod) {
        List<ContainerStatus> statuses = new ArrayList<>();
        Optional.ofNullable(pod.getStatus()).ifPresent(status -> {
            Optional.ofNullable(status.getInitContainerStatuses()).ifPresent(statuses::addAll);
            Optional.ofNullable(status.getContainerStatuses()).ifPresent(statuses::addAll);
        });
        return statuses;
    }

    public static int restarts(Pod pod) {
        return allContainerStatuses(pod).stream()
                .mapToInt(cs -> Optional.ofNullable(cs.getRestartCount()).orElse(0))
                .sum();
    }

    /**
     * Returns the failure reason of a single container status, or an empty string when it looks fine.
     */
    public static String containerFailure(ContainerStatus status) {
        if (status == null || status.getState() == null) {
            return "";
        }
        var state = status.getState();
        if (state.getWaiting() != null && isFailureReason(state.getWaiting().getReason())) {
            return state.getWaiting().getReason();
        }
        if (state.getTerminated() != null) {
            Integer exitCode = state.getTerminated().getExitCode();
            if (exitCode != null && exitCode != 0) {
                String reason = state.getTerminated().getReason();
                return reason != null && !reason.isBlank() ? reason + " (exit " + exitCode + ")" : "Terminated (exit " + exitCode + ")";
            }
        }
        return "";
    }

    /**
     * Returns why a pod is unhealthy, or an empty string when it is running (or completed) normally.
     */
    public static String failureReason(Pod pod) {
        String phase = phase(pod);
        if ("Succeeded".equalsIgnoreCase(phase)) {
            return "";
        }
        if ("Failed".equalsIgnoreCase(phase)) {
            String reason = Optional.ofNullable(pod.getStatus()).map(PodStatus::getReason).orElse(null);
            return reason != null && !reason.isBlank() ? reason : "Failed";
        }
        for (ContainerStatus status : allContainerStatuses(pod)) {
            String failure = containerFailure(status);
            if (!failure.isEmpty()) {
                return failure;
            }
        }
        if ("Pending".equalsIgnoreCase(phase)) {
            for (PodCondition condition : conditions(pod)) {
                if ("PodScheduled".equalsIgnoreCase(condition.getType()) && "False".equalsIgnoreCase(condition.getStatus())) {
                    return condition.getReason() != null ? condition.getReason() : "Unschedulable";
                }
            }
        }
        return "";
    }

    public static boolean isFailureReason(String reason) {
        return reason != null && FAILURE_REASONS.contains(reason);
    }

    public static boolean isSidecarName(String name) {
        if (name == null) {
            return false;
        }
        String value = name.toLowerCase(Locale.ROOT);
        return value.equals("istio-proxy")
                || value.equals("linkerd-proxy")
                || value.equals("envoy")
                || value.endsWith("-proxy")
                || value.endsWith("-sidecar");
    }

    private static List<PodCondition> conditions(Pod pod) {
        return Optional.ofNullable(pod.getStatus()).map(PodStatus::getConditions).orElse(List.of());
    }
}
