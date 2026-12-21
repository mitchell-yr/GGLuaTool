-- Compile this file with the app's GG Lua profile to produce
-- gg_lua_app_compiler_probe.luac for the GG-side differential runner.
return {
  suite = "gg-diff-45-v1",
  idiv_positive = function(a, b) return a // b end,
  idiv_negative_positive = function(a, b) return a // b end,
  idiv_positive_negative = function(a, b) return a // b end,
  idiv_negative_negative = function(a, b) return a // b end,
  mod_positive = function(a, b) return a % b end,
  mod_negative_positive = function(a, b) return a % b end,
  mod_positive_negative = function(a, b) return a % b end,
  mod_negative_negative = function(a, b) return a % b end,
  mod_divide_by_zero = function(a, b) return a % b end,
  div_first_integer = function(a, b) return a / b end,
  div_first_float = function(a, b) return a / b end,
  div_by_zero = function(a, b) return a / b end,
  add_first_integer = function(a, b) return a + b end,
  add_first_float = function(a, b) return a + b end,
  bnot_zero = function(a) return ~a end,
  bnot_positive = function(a) return ~a end,
  bnot_negative = function(a) return ~a end,
  band = function(a, b) return a & b end,
  band_reg_const = function(a) return a & 3 end,
  band_const_reg = function(a) return 3 & a end,
  band_negative = function(a, b) return a & b end,
  band_integral_float = function(a, b) return a & b end,
  band_fractional_float = function(a, b) return a & b end,
  bor = function(a, b) return a | b end,
  bxor = function(a, b) return a ~ b end,
  shl = function(a, b) return a << b end,
  shl_reg_const = function(a) return a << 2 end,
  shl_const_reg = function(a) return 2 << a end,
  shl_zero = function(a, b) return a << b end,
  shl_negative_count = function(a, b) return a << b end,
  shl_large_count = function(a, b) return a << b end,
  shr = function(a, b) return a >> b end,
  shr_reg_const = function(a) return a >> 2 end,
  shr_const_reg = function(a) return 32 >> a end,
  shr_zero = function(a, b) return a >> b end,
  shr_negative_count = function(a, b) return a >> b end,
  shr_large_count = function(a, b) return a >> b end,
  shr_negative_value = function(a, b) return a >> b end,
  precedence_bitwise = function() return 1 | 2 & 4 end,
  precedence_shift = function() return 1 + 2 << 3 end,
  precedence_xor = function() return 1 | 3 ~ 1 & 2 end,
  large_integer_literal = function() return 9007199254740993 // 1 end,
  hex_integer_literal = function() return 0x7fffffffffffffff & 255 end,
  scientific_literal = function() return 1e20 // 3 end,
  control_flow_closure = function(limit, delta)
    local total = 0
    for i = 1, limit do
      if (i & 1) ~= 0 then
        total = total + (i << 1)
      end
    end
    local captured = total
    local function finish(extra)
      return (captured + extra) ~ 3
    end
    return finish(delta)
  end,
}
