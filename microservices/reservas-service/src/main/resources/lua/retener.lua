-- Retiene varias butacas de una función para un usuario: todas o ninguna.
-- KEYS[1] vendidas:{funcion}        (SET de butacas vendidas)
-- KEYS[2] retenidas:{funcion}:{email} (ZSET butaca -> vencimiento en ms)
-- KEYS[3..] retencion:{funcion}:{butaca}
-- ARGV[1] email, ARGV[2] duración en ms, ARGV[3] máximo por usuario, ARGV[4..] butacas
local email, duracion, maximo = ARGV[1], tonumber(ARGV[2]), tonumber(ARGV[3])
local t = redis.call('TIME')
local ahora = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)
redis.call('ZREMRANGEBYSCORE', KEYS[2], '-inf', ahora)

local nuevas = 0
for i = 3, #KEYS do
  local butaca = ARGV[i + 1]
  if redis.call('SISMEMBER', KEYS[1], butaca) == 1 then
    return {'VENDIDA', butaca}
  end
  local valor = redis.call('GET', KEYS[i])
  if valor then
    if string.match(valor, '^([^|]*)') ~= email then
      return {'RETENIDA', butaca}
    end
  else
    nuevas = nuevas + 1
  end
end
if redis.call('ZCARD', KEYS[2]) + nuevas > maximo then
  return {'MAXIMO', tostring(maximo)}
end

local vence = ahora + duracion
for i = 3, #KEYS do
  redis.call('SET', KEYS[i], email, 'PX', duracion)
  redis.call('ZADD', KEYS[2], vence, ARGV[i + 1])
end
redis.call('PEXPIRE', KEYS[2], duracion * 2)
return {'OK', tostring(vence)}
