# IzyKube
# Copyright (c) 2026-present Izylife Solutions s.r.l.
# Author: Giuseppe Cassata
#
# This program is free software: you can redistribute it and/or modify
# it under the terms of the GNU Affero General Public License as
# published by the Free Software Foundation, either version 3 of the
# License, or (at your option) any later version.

# Deploy IzyKube into a namespace and open its dashboard:
#   make deploy NS=ssi-demo      build the image, load it into k3s, install IzyKube in ssi-demo
#   make dashboard NS=ssi-demo   port-forward to http://localhost:8090 and open the browser
#   make undeploy NS=ssi-demo    remove IzyKube from ssi-demo (nothing else in it is touched)
# SCOPE=namespace (default): IzyKube diagrams only the namespace it runs in (read-only Role).
# SCOPE=cluster: IzyKube, installed in NS (e.g. NS=izykube), can diagram every namespace
#   (read-only ClusterRole izykube-viewer-<NS>).
# The cluster itself is not managed here (local k3s: make -C ../common up).
SHELL := /bin/bash
.SHELLFLAGS := -eu -o pipefail -c

NS           ?=
KUBECONFIG   ?= $(HOME)/.kube/config
KUBE_CONTEXT ?= k3s
IMAGE        ?= izykube:dev
# k3s: import the locally built image into the k3s containerd (sudo). none: IMAGE is pulled from a registry.
LOAD         ?= k3s
PORT         ?= 8090
SCOPE        ?= namespace
OPEN         ?= 1
KCTL         := kubectl --kubeconfig $(KUBECONFIG) --context $(KUBE_CONTEXT)
RENDER        = sed -e 's\#__NAMESPACE__\#$(NS)\#g' -e 's\#__IMAGE__\#$(IMAGE)\#g' -e 's\#__SCOPE__\#$(SCOPE)\#g'

.PHONY: help build deploy dashboard undeploy status test check-ns

help: ## List targets
	@grep -hE '^[a-z0-9-]+:.*## ' $(MAKEFILE_LIST) | awk -F':.*## ' '{printf "  %-10s %s\n", $$1, $$2}'

check-ns:
	@[ -n "$(NS)" ] || { echo "ERROR: set the namespace, e.g. make $(MAKECMDGOALS) NS=ssi-demo" >&2; exit 1; }
	@case "$(SCOPE)" in namespace|cluster) ;; *) echo "ERROR: SCOPE must be namespace or cluster" >&2; exit 1;; esac
	@$(KCTL) get --raw /readyz >/dev/null 2>&1 || { echo "ERROR: context '$(KUBE_CONTEXT)' is not reachable (local k3s: make -C ../common up)" >&2; exit 1; }
	@$(KCTL) get namespace "$(NS)" >/dev/null 2>&1 || { echo "ERROR: namespace '$(NS)' does not exist on context '$(KUBE_CONTEXT)'" >&2; exit 1; }

build: ## Build the IzyKube image (IMAGE, default izykube:dev)
	docker build -t $(IMAGE) .

deploy: check-ns ## Build and install IzyKube into namespace NS (SCOPE=cluster: show every namespace; sudo for the k3s image import)
	@if [ "$(LOAD)" = k3s ]; then \
	  $(MAKE) --no-print-directory build; \
	  echo "Importing $(IMAGE) into k3s containerd"; \
	  docker save $(IMAGE) | sudo k3s ctr images import - >/dev/null; \
	fi
	$(RENDER) deploy/izykube.yaml | $(KCTL) apply -f -
	@if [ "$(SCOPE)" = cluster ]; then \
	  $(RENDER) deploy/izykube-cluster.yaml | $(KCTL) apply -f -; \
	else \
	  $(RENDER) deploy/izykube-cluster.yaml | $(KCTL) delete --ignore-not-found -f - >/dev/null; \
	fi
	# same tag on every build: restart so the new image is used
	$(KCTL) -n $(NS) rollout restart deployment/izykube >/dev/null
	$(KCTL) -n $(NS) rollout status deployment/izykube --timeout=180s
	@echo "IzyKube is running in $(NS) (scope: $(SCOPE)): make dashboard NS=$(NS)"

dashboard: check-ns ## Port-forward the IzyKube dashboard of NS to http://localhost:PORT (default 8090) and open it
	@$(KCTL) -n $(NS) get service izykube >/dev/null 2>&1 || { echo "ERROR: IzyKube is not deployed in $(NS): make deploy NS=$(NS)" >&2; exit 1; }
	@echo "IzyKube dashboard for $(NS): http://localhost:$(PORT)   (Ctrl+C to stop)"
	@if [ "$(OPEN)" = 1 ] && command -v xdg-open >/dev/null; then (sleep 2; xdg-open http://localhost:$(PORT) >/dev/null 2>&1) & fi
	$(KCTL) -n $(NS) port-forward service/izykube $(PORT):80

undeploy: check-ns ## Remove IzyKube from namespace NS (only its own objects, ClusterRole included)
	$(RENDER) deploy/izykube.yaml | $(KCTL) delete --ignore-not-found -f -
	$(RENDER) deploy/izykube-cluster.yaml | $(KCTL) delete --ignore-not-found -f -

status: check-ns ## IzyKube pod and service in NS
	$(KCTL) -n $(NS) get deploy,pods,svc -l app.kubernetes.io/name=izykube

test: ## Backend and frontend unit tests
	./mvnw -B -ntp -q -pl backend test
	cd frontend && npm test -- --watch=false --browsers=ChromeHeadless
