const { chromium } = require('playwright');
(async () => {
  const b = await chromium.launch({args:['--use-gl=angle','--use-angle=swiftshader','--enable-unsafe-swiftshader']});
  for (const v of (process.argv[2]||'play').split(',')) {
    const p = await b.newPage({viewport:{width:844,height:390}});
    p.on('console', m => console.log(v, m.type(), m.text()));
    p.on('pageerror', e => console.log(v, 'ERR', e.message));
    await p.goto(`http://localhost:8765/tools/model_preview.html?view=${v}&dpr=2`);
    await p.waitForFunction(() => window.__done, null, {timeout: 60000});
    await p.screenshot({path: `shot_${v}.png`});
  }
  await b.close();
})();
