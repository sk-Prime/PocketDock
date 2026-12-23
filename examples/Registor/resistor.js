const NAMES=['Black','Brown','Red','Orange','Yellow','Green','Blue','Violet','Grey','White','Gold','Silver','None'];
const HEX=['#000000','#761d1d','#cc0000','#ff9900','#ffff00','#008000','#0000cc','#550055','#707070','#ffffff','#b8860b','#c0c0c0','transparent'];
const TOL={1:1,2:2,3:.05,4:.02,5:.5,6:.25,7:.1,8:.01,10:5,11:10,12:20};
const DIGITS=[0,1,2,3,4,5,6,7,8,9];
const $=id=>document.getElementById(id);
const rand=list=>list[Math.floor(Math.random()*list.length)];
const load=()=>{try{return Number(localStorage.getItem('resistor-best'))||0}catch(e){return 0}};
const save=v=>{try{localStorage.setItem('resistor-best',v)}catch(e){}};

// state: s holds colors for SVG stripes 1-5
let mode='learn', s=[1,0,2,0,10], four=true, pick=0, game;
let learned={s:[...s],four};

const stripes=()=>four?[0,1,2,4]:[0,1,2,3,4];
const role=i=>i===4?'Tolerance':i===(four?2:3)?'Multiply':'Digit';
const mult=c=>c===10?.1:c===11?.01:10**c;
const ohms=()=>(four?s[0]*10+s[1]:s[0]*100+s[1]*10+s[2])*mult(s[four?2:3]);
function fmt(v){
  const [d,u]=v>=1e9?[1e9,'G']:v>=1e6?[1e6,'M']:v>=1e3?[1e3,'k']:[1,''];
  return parseFloat((v/d).toPrecision(6))+' '+u+'Ω';
}
const label=v=>fmt(v)+' ±'+TOL[s[4]]+'%';
const explain=()=>stripes().map(i=>NAMES[s[i]]+' '+(i===4?'±'+TOL[s[i]]+'%':role(i)==='Multiply'?'×'+fmt(mult(s[i])).replace(' Ω','').replace('Ω',''):s[i])).join(', ');

function button(text,cls,onclick){
  const b=document.createElement('button');
  b.textContent=text; b.className=cls; b.onclick=onclick;
  return b;
}
function draw(){
  for(let i=0;i<5;i++){
    const el=$('res-stripe'+(i+1));
    el.style.fill=HEX[s[i]];
    el.style.visibility=stripes().includes(i)&&s[i]!==12?'visible':'hidden';
  }
  $('bands').replaceChildren(...stripes().map(i=>{
    const b=button('',mode==='learn'&&i===pick?'on':'',()=>select(i));
    const sw=document.createElement('i'); sw.style.background=HEX[s[i]];
    b.append(sw,NAMES[s[i]]);
    b.setAttribute('aria-label',role(i)+' band, '+NAMES[s[i]]);
    return b;
  }));
}
function select(i){ if(mode==='learn'){pick=i;learn();} }

function learn(){
  $('value').textContent=label(ohms());
  $('note').textContent=explain();
  draw();
  const options=pick===4?Object.keys(TOL).map(Number):role(pick)==='Multiply'?[...DIGITS,10,11]:DIGITS;
  const grid=document.createElement('div'); grid.className='grid colors';
  options.forEach(c=>{
    const b=button(NAMES[c],'',()=>{s[pick]=c;learn();});
    b.style.background=c===12?'var(--dock-surface)':HEX[c];
    b.style.color=c===12?'var(--dock-text)':[4,9,11,3].includes(c)?'#000':'#fff';
    grid.append(b);
  });
  const bands=button(four?'Switch to 5 bands':'Switch to 4 bands','secondary wide',()=>{
    four=!four; pick=0; learn();
  });
  $('panel').replaceChildren(grid,bands);
}

function stats(){
  $('stats').textContent='';
  [['Score',game.score],['Streak',game.streak],['Lives','♥'.repeat(game.lives)||'0'],['Best',load()]].forEach(([k,v])=>{
    const e=document.createElement('span'); e.textContent=k+' '+v; $('stats').append(e);
  });
}
function start(){ game={score:0,streak:0,lives:3,right:0}; question(); }
function question(){
  four=game.right<5;
  s=[rand(DIGITS.slice(1)),rand(DIGITS),rand(DIGITS),0,rand(four?[10,11]:[1,2,5,6,7])];
  s[four?2:3]=rand(four?[0,1,2,3,4,5,6]:[0,1,2,3,4]);
  const answer=ohms(), choices=new Set([fmt(answer)]);
  const step=10**s[four?2:3];
  const wrong=[answer*10,answer/10,answer+step,answer-step,answer*100,answer+10*step]
    .filter(v=>v>0).sort(()=>Math.random()-.5);
  for(const v of wrong){ if(choices.size<4) choices.add(fmt(v)); }
  $('value').textContent='? Ω';
  $('note').textContent=four?'What is this resistor’s value?':'Level 2: five bands. What is the value?';
  draw(); stats();
  const grid=document.createElement('div'); grid.className='grid two';
  [...choices].sort(()=>Math.random()-.5).forEach(c=>grid.append(button(c,'secondary',e=>check(e.target,c,fmt(answer),grid))));
  $('panel').replaceChildren(grid);
}
function check(el,chosen,correct,grid){
  [...grid.children].forEach(b=>{b.disabled=true;if(b.textContent===correct)b.classList.add('right');});
  const ok=chosen===correct;
  if(ok){game.streak++;game.right++;game.score+=10+2*(game.streak-1);}
  else{game.streak=0;game.lives--;el.classList.add('wrong');}
  if(game.score>load()) save(game.score);
  stats();
  $('value').textContent=label(ohms());
  const over=game.lives===0;
  $('note').textContent=(over?'Game over. ':ok?'Correct! ':'Not quite. ')+explain();
  $('panel').append(button(over?'Play again':'Next resistor','wide',over?start:question));
}

function setMode(m){
  if(m===mode) return;
  if(mode==='learn') learned={s:[...s],four};
  mode=m;
  $('tab-learn').className=m==='learn'?'':'secondary';
  $('tab-play').className=m==='play'?'':'secondary';
  $('stats').hidden=m!=='play';
  if(m==='play') start();
  else { s=[...learned.s]; four=learned.four; pick=0; learn(); }
}
$('tab-learn').onclick=()=>setMode('learn');
$('tab-play').onclick=()=>setMode('play');
for(let i=0;i<5;i++) $('res-stripe'+(i+1)).onclick=()=>select(i);
learn();
