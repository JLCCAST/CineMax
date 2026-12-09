-- Libera las butacas que el usuario tiene retenidas; las de otros no se tocan.
-- KEYS[1] retenidas:{funcion}:{email}, KEYS[2..] retencion:{funcion}:{butaca}
-- ARGV[1] email, ARGV[2..] butacas. Devuelve las butacas liberadas.
local email = ARGV[1]
local liberadas = {}
for i = 2, #KEYS do
  local valor = redis.call('GET', KEYS[i])
  if valor and string.match(valor, '^([^|]*)') == email then
    redis.call('DEL', KEYS[i])
    redis.call('ZREM', KEYS[1], ARGV[i])
    table.insert(liberadas, ARGV[i])
  end
end
return liberadas
