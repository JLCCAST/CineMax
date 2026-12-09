-- Facturación, antes de guardar una venta: todas las butacas tienen que estar
-- retenidas por ese usuario. Si lo están, se marcan con el idCompra y su
-- vencimiento se extiende al mínimo indicado, para que no venzan en pleno pago.
-- KEYS[1] retenidas:{funcion}:{email}, KEYS[2..] retencion:{funcion}:{butaca}
-- ARGV[1] email, ARGV[2] idCompra, ARGV[3] mínimo en ms, ARGV[4..] butacas
local email, idCompra, minimo = ARGV[1], ARGV[2], tonumber(ARGV[3])
for i = 2, #KEYS do
  local valor = redis.call('GET', KEYS[i])
  if not valor or string.match(valor, '^([^|]*)') ~= email then
    return {'NO', ARGV[i + 2]}
  end
end
local t = redis.call('TIME')
local ahora = tonumber(t[1]) * 1000 + math.floor(tonumber(t[2]) / 1000)
local mayor = 0
for i = 2, #KEYS do
  local resta = math.max(redis.call('PTTL', KEYS[i]), minimo)
  redis.call('SET', KEYS[i], email .. '|' .. idCompra, 'PX', resta)
  redis.call('ZADD', KEYS[1], ahora + resta, ARGV[i + 2])
  mayor = math.max(mayor, resta)
end
if redis.call('PTTL', KEYS[1]) < mayor then
  redis.call('PEXPIRE', KEYS[1], mayor)
end
return {'OK'}
