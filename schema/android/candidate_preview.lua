-- SPDX-License-Identifier: GPL-3.0-or-later
-- Only change the display annotation; keep the candidate's text, weight and code.
local function preview(input,env)
  local first=true
  for c in input:iter() do
    local item=c:get_genuine()
    if first then
      first=false
      local text=c.preedit or ""
      if text=="" then text=item.preedit or "" end
      if text=="" then text=env.engine.context.input or "" end
      text=text:gsub("%s+","'"):gsub("^'+",""):gsub("'+$","")
      -- Size the annotation by estimated glyph width, keeping complete syllables.
      local function width(s)
        local w=0
        for _,point in utf8.codes(s) do
          local ch=utf8.char(point)
          if ch=="'" or ch=="i" or ch=="l" or ch=="j" then w=w+0.25
          elseif ch=="m" or ch=="w" then w=w+0.87
          elseif point<128 then w=w+0.56
          else w=w+1 end
        end
        return w
      end
      if utf8.len(text) and width(text)>18.6 then
        local rest=text
        while width(rest)>17.5 do
          local cut=rest:find("'",1,true)
          if cut and cut<#rest then rest=rest:sub(cut+1)
          else rest=rest:sub(utf8.offset(rest,2)) end
        end
        text="…"..rest
      end
      item.comment=text
    else
      item.comment=""
    end
    yield(c)
  end
end
return preview
