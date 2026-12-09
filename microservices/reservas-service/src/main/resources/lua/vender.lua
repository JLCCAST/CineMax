-- VentaConfirmada: las butacas pasan a vendidas y sus retenciones se borran.
-- Es idempotente: repetirlo no cambia nada.
-- KEYS[1] vendidas:{funcion}, KEYS[2] retenidas:{funcion}:{email},
-- KEYS[3..] retencion:{funcion}:{butaca}
-- ARGV[1] vigencia del SET en ms, ARGV[2..] butacas. Devuelve cuántas eran nuevas.
local nuevas = 0
for i = 3, #KEYS do
  local butaca = ARGV[i - 1]
  nuevas = nuevas + redis.call('SADD', KEYS[1], butaca)
  redis.call('DEL', KEYS[i])
  redis.call('ZREM', KEYS[2], butaca)
end
redis.call('PEXPIRE', KEYS[1], tonumber(ARGV[1]))
return nuevas
