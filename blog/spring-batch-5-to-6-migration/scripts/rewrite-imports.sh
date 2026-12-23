#!/usr/bin/env bash
# Rewrites Spring Batch 5 package names to Batch 6 in every .java and .kt file under a directory.
# Usage: scripts/rewrite-imports.sh path/to/src
#
# It edits files in place, so commit first. It cannot fix wildcard imports such as
# org.springframework.batch.core.*, because those classes went to five different packages.
set -euo pipefail

find "${1:?usage: rewrite-imports.sh <source directory>}" -type f \( -name '*.java' -o -name '*.kt' \) -print0 |
  xargs -0 perl -pi -e '
    s/\borg\.springframework\.batch\.(item|repeat|support|poller)\./org.springframework.batch.infrastructure.$1./g;
    s/\bbatch\.core\.JobParametersInvalidException\b/batch.core.job.parameters.InvalidJobParametersException/g;
    s/\bJobParametersInvalidException\b/InvalidJobParametersException/g;
    s/\bbatch\.core\.((?:Composite|Default)?JobParameters?(?:Builder|Incrementer|Validator)?)\b/batch.core.job.parameters.$1/g;
    s/\bbatch\.core\.job\.((?:Composite|Default)JobParametersValidator)\b/batch.core.job.parameters.$1/g;
    s/\bbatch\.core\.launch\.support\.(RunIdIncrementer|DataFieldMaxValueJobParametersIncrementer)\b/batch.core.job.parameters.$1/g;
    s/\bbatch\.core\.(Job|JobExecution|JobInstance|JobExecutionException|JobInterruptedException|JobKeyGenerator|DefaultJobKeyGenerator|StartLimitExceededException|UnexpectedJobExecutionException)\b(?!\.)/batch.core.job.$1/g;
    s/\bbatch\.core\.(Step|StepContribution|StepExecution)\b(?!\.)/batch.core.step.$1/g;
    s/\bbatch\.core\.((?:Chunk|ItemProcess|ItemRead|ItemWrite|JobExecution|Skip|StepExecution|Step)Listener)\b/batch.core.listener.$1/g;
    s/\bbatch\.core\.explore\./batch.core.repository.explore./g;
    s/\bbatch\.core\.partition\.support\.(Partitioner|PartitionNameProvider|PartitionStep|StepExecutionAggregator)\b/batch.core.partition.$1/g;
    s/\bbatch\.core\.repository\.(JobExecutionAlreadyRunningException|JobInstanceAlreadyCompleteException|JobRestartException)\b/batch.core.launch.$1/g;
    s/\bbatch\.core\.repository\.dao\.(Jdbc\w+Dao)\b/batch.core.repository.dao.jdbc.$1/g;
    s/\bbatch\.core\.repository\.dao\.(Mongo\w+)\b/batch.core.repository.dao.mongodb.$1/g;
  '
