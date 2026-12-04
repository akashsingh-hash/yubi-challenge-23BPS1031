IMAGE ?= voiceguard:local

.PHONY: run
run:
	docker build -t $(IMAGE) .
	docker run --rm -v "$(CURDIR)/output:/app/output" $(IMAGE) --input /app/data/sample/calls.jsonl --policy /app/policies/policy-v1.json --out /app/output
