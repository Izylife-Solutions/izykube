# IzyKube
# Copyright (c) 2026-present Izylife Solutions s.r.l.
# Author: Giuseppe Cassata
#
# This program is free software: you can redistribute it and/or modify
# it under the terms of the GNU Affero General Public License as
# published by the Free Software Foundation, either version 3 of the
# License, or (at your option) any later version.

# Install IzyKube in the cluster (namespace izykube) and open its dashboard:
#   make deploy        build the image, load it into k3s, apply deploy/izykube.yaml
#   make dashboard     port-forward http://localhost:8090 and open the browser
#   make undeploy      remove IzyKube (namespace izykube, ClusterRole and ClusterRoleBinding izykube)
# Without a local build: kubectl apply -f deploy/izykube.yaml (image gcassata/izykube:latest).
# The cluster itself is not managed here (local k3s: make -C ../common up).
SHELL := /bin/bash
.SHELLFLAGS := -eu -o pipefail -c

NS           := izykube
KUBECONFIG   ?= $(HOME)/.kube/config
KUBE_CONTEXT ?= k3s
IMAGE        ?= izykube:dev
# k3s: build locally and import the image into the k3s containerd (sudo).
# none: use the published image gcassata/izykube:latest from Docker Hub.
LOAD         ?= k3s
PORT         ?= 8090
OPEN         ?= 1
KCTL         := kubectl --kubeconfig $(KUBECONFIG) --context $(KUBE_CONTEXT)
PUBLISHED    := gcassata/izykube:latest
ifeq ($(LOAD),k3s)
RENDER        = sed -e 's\#image: $(PUBLISHED)\#image: $(IMAGE)\#' -e 's\#imagePullPolicy: Always\#imagePullPolicy: IfNotPresent\#'
else
RENDER        = cat
endif

.PHONY: help build deploy dashboard undeploy status test check-cluster

help: ## List targets
	@grep -hE '^[a-z0-9-]+:.*## ' $(MAKEFILE_LIST) | awk -F':.*## ' '{printf "  %-10s %s\n", $$1, $$2}'

check-cluster:
	@$(KCTL) get --raw /readyz >/dev/null 2>&1 || { echo "ERROR: context '$(KUBE_CONTEXT)' is not reachable (local k3s: make -C ../common up)" >&2; exit 1; }

build: ## Build the IzyKube image (IMAGE, default izykube:dev)
	docker build -t $(IMAGE) .

deploy: check-cluster ## Install IzyKube in namespace izykube (LOAD=k3s: local build, sudo for the import; LOAD=none: published image)
	@if [ "$(LOAD)" = k3s ]; then \
	  $(MAKE) --no-print-directory build; \
	  echo "Importing $(IMAGE) into k3s containerd"; \
	  docker save $(IMAGE) | sudo k3s ctr images import - >/dev/null; \
	fi
	$(RENDER) deploy/izykube.yaml | $(KCTL) apply -f -
	# same tag on every build: restart so the new image is used
	$(KCTL) -n $(NS) rollout restart deployment/izykube >/dev/null
	$(KCTL) -n $(NS) rollout status deployment/izykube --timeout=180s
	@echo "IzyKube is running: make dashboard"

dashboard: check-cluster ## Port-forward the dashboard to http://localhost:PORT (default 8090) and open it
	@$(KCTL) -n $(NS) get service izykube >/dev/null 2>&1 || { echo "ERROR: IzyKube is not installed: make deploy" >&2; exit 1; }
	@echo "IzyKube dashboard: http://localhost:$(PORT)   (Ctrl+C to stop)"
	@if [ "$(OPEN)" = 1 ] && command -v xdg-open >/dev/null; then (sleep 2; xdg-open http://localhost:$(PORT) >/dev/null 2>&1) & fi
	$(KCTL) -n $(NS) port-forward service/izykube $(PORT):80

undeploy: check-cluster ## Remove IzyKube (namespace izykube and its ClusterRole); nothing else is touched
	$(KCTL) delete --ignore-not-found -f deploy/izykube.yaml

status: check-cluster ## IzyKube pod and service
	$(KCTL) -n $(NS) get deploy,pods,svc -l app.kubernetes.io/name=izykube

test: ## Backend and frontend unit tests
	./mvnw -B -ntp -q -pl backend test
	cd frontend && npm test -- --watch=false --browsers=ChromeHeadless
