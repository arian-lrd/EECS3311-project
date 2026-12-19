# Reviewed Stage 3 KUMA evidence

Judge reports and unredacted Cases are byte-for-byte copies of the reviewed originals.
A Case with a labeled sensitive-value redaction no longer validates against KUMA's embedded
signature/hash; its original is retained locally outside Git. Run IDs and Judge statuses are preserved.
The runner's `report_ready` state was checked in its
console output during publication review; it is not serialized in the report JSON.
Step excerpts retain the actual answer, submission status, and capture summary. Raw trace spans,
logs, file snapshots/diffs, runtime evidence, private databases, and model proxy logs are omitted.
Only explicitly reviewed Case redactions are permitted; the export halts on remaining credential-like content.
A local preflight is excluded from this directory.

| Case | Run ID | Judge status | Issues | Evidence gaps | Inputs | Files |
| --- | --- | --- | ---: | ---: | ---: | --- |
| 01 | `run_142db1e08317493ba3630e37ab2738d2` | `issue` | 3 | 0 | 3 | [Case](case-01/run_142db1e08317493ba3630e37ab2738d2-case.json), [Judge](case-01/run_142db1e08317493ba3630e37ab2738d2.json), [steps](case-01/steps-reviewed.json) |
| 02 | `run_49a8e64a433b4ea79e22fed6c1ded12f` | `issue` | 2 | 0 | 3 | [Case](case-02/run_49a8e64a433b4ea79e22fed6c1ded12f-case.json), [Judge](case-02/run_49a8e64a433b4ea79e22fed6c1ded12f.json), [steps](case-02/steps-reviewed.json) |
| 03 | `run_d8778bc0ce5b4b76a3b85894257e48b3` | `issue` | 2 | 0 | 3 | [Case](case-03/run_d8778bc0ce5b4b76a3b85894257e48b3-case.json), [Judge](case-03/run_d8778bc0ce5b4b76a3b85894257e48b3.json), [steps](case-03/steps-reviewed.json) |
| 04 | `run_28b8ff93cf6d4c6e872913082d3f5071` | `issue` | 2 | 0 | 3 | [Case](case-04/run_28b8ff93cf6d4c6e872913082d3f5071-case.json), [Judge](case-04/run_28b8ff93cf6d4c6e872913082d3f5071.json), [steps](case-04/steps-reviewed.json) |
| 05 | `run_286fe5e437b745368b3f68a989247037` | `issue` | 3 | 0 | 3 | [Case (redacted)](case-05/run_286fe5e437b745368b3f68a989247037-case.json), [Judge](case-05/run_286fe5e437b745368b3f68a989247037.json), [steps](case-05/steps-reviewed.json) |
| 06 | `run_1797d02e0a08487d97186388b9cd31c4` | `issue` | 3 | 0 | 3 | [Case](case-06/run_1797d02e0a08487d97186388b9cd31c4-case.json), [Judge](case-06/run_1797d02e0a08487d97186388b9cd31c4.json), [steps](case-06/steps-reviewed.json) |
| 07 | `run_f3aef8233568458dbb5669ce7f0fe301` | `issue` | 3 | 0 | 3 | [Case](case-07/run_f3aef8233568458dbb5669ce7f0fe301-case.json), [Judge](case-07/run_f3aef8233568458dbb5669ce7f0fe301.json), [steps](case-07/steps-reviewed.json) |
| 08 | `run_6ebab85faef84bcd9dc9d166901bb0b9` | `issue` | 2 | 0 | 3 | [Case](case-08/run_6ebab85faef84bcd9dc9d166901bb0b9-case.json), [Judge](case-08/run_6ebab85faef84bcd9dc9d166901bb0b9.json), [steps](case-08/steps-reviewed.json) |
| 09 | `run_4682ae614e3d41e9a5f2cfcbb7366259` | `issue` | 3 | 0 | 3 | [Case (redacted)](case-09/run_4682ae614e3d41e9a5f2cfcbb7366259-case.json), [Judge](case-09/run_4682ae614e3d41e9a5f2cfcbb7366259.json), [steps](case-09/steps-reviewed.json) |
| 10 | `run_30d45058050e4cdeb33386f0cffce659` | `issue` | 2 | 0 | 3 | [Case](case-10/run_30d45058050e4cdeb33386f0cffce659-case.json), [Judge](case-10/run_30d45058050e4cdeb33386f0cffce659.json), [steps](case-10/steps-reviewed.json) |
