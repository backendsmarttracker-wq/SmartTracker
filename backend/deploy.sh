#!/usr/bin/env bash
# Retired. Use deploy/deploy.sh <git-sha> (CI-built images, migrate job, health checks, rollback).
# The single production path is deploy/ at the repository root (see deploy/RUNBOOKS.md).
echo "Retired: Use deploy/deploy.sh <git-sha> (CI-built images, migrate job, health checks, rollback). See deploy/RUNBOOKS.md." >&2
exit 1
