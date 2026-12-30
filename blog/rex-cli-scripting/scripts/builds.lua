-- Build both services side by side and exit 1 if either fails.
-- Usage: rex do -s SESSION scripts/builds.lua dir="$PWD"
local names = { "inventory", "orders" }

local function build(name)
  return rex.layout.block{
    flavor  = "com.superlogical.terminal.shell",
    options = {
      command = { "sh", "-c", 'cd "$1" && exec ./mvnw -B verify', "sh", rex.args.dir .. "/" .. name },
      exit    = { on_completion = false },  -- keep the output
    },
  }
end

local w, err = rex.session.new_window{
  layout = rex.layout.horizontal(0.5, build(names[1]), build(names[2])),
}
if err ~= nil then error(err, 0) end

local codes, failed = {}, false
for _ = 1, #w.block_ids do
  local ev = rex.wait("terminal.child_exited", function(ev)
    return ev.block_id == w.block_ids[1] or ev.block_id == w.block_ids[2]
  end, 300)
  if ev == nil then error("timed out", 0) end
  local name = ev.block_id == w.block_ids[1] and names[1] or names[2]
  codes[name] = ev.exit_code
  failed = failed or ev.exit_code ~= 0
end

print(rex.json.encode(codes))
rex.stop(failed and 1 or 0)
