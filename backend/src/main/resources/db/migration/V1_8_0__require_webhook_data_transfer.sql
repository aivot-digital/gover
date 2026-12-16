-- Make the former runtime default of the webhook trigger's "Datenübernahme" explicit before the selection becomes
-- required. The process worker checks required fields at runtime, so published webhook nodes without a value would
-- fail. Preserve configured values and the other settings of the node.
UPDATE process_nodes
SET configuration = jsonb_set(configuration, '{data_transfer}', '{"type":"Literal","value":"automatic"}'::jsonb, true)
WHERE process_node_definition_key = 'de.aivot.core.webhook'
  AND process_node_definition_version = 1
  AND jsonb_typeof(configuration) = 'object'
  AND (
      NOT (configuration ? 'data_transfer')
      OR configuration -> 'data_transfer' = 'null'::jsonb
      OR (
          configuration #>> '{data_transfer,type}' = 'Literal'
          AND configuration #>> '{data_transfer,value}' IS NULL
      )
  );
