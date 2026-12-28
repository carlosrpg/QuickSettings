// "Open my car": the car's page over the internet, from its code or link. Typed once and kept in this
// browser only, so no car's address is ever on this public page. The car answers only phones paired with it.
const RELAY = "https://qs-relay.carlosrpg.workers.dev/c/";
const form = document.getElementById("mycar");
const input = form.elements.car;
const wrong = form.querySelector("[role=alert]");
try { input.value = localStorage.getItem("qs.car") || ""; } catch (e) {}
form.addEventListener("submit", ev => {
  ev.preventDefault();
  const typed = input.value.trim();
  // A whole link counts by its /c/<code>/ part; the relay used is always this one.
  const code = (typed.match(/\/c\/([^/?#]+)/) || [null, typed])[1];
  wrong.hidden = /^[A-Za-z0-9_-]{8,64}$/.test(code);
  if (!wrong.hidden) return input.focus();
  try { localStorage.setItem("qs.car", code); } catch (e) {}
  location.href = `${RELAY}${code}/`;
});
