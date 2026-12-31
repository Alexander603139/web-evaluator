ALTER TABLE jobs DROP CONSTRAINT jobs_scenario_type_check;
ALTER TABLE jobs ADD CONSTRAINT jobs_scenario_type_check
    CHECK (scenario_type IN ('BDD','EXPLORATORY','MONKEY','AI_DRIVEN','MONKEY_AI','BDD_AI'));