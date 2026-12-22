// Arquivos são lidos somente na memória do navegador. Não executar conteúdo incorporado.
export async function ler(file){
 if(!file.size||file.size>5*1024*1024)throw Error('Escolha um arquivo de até 5 MB.');
 const bytes=new Uint8Array(await file.arrayBuffer());
 let texto='',avisos=[];
 if(/\.pdf$/i.test(file.name)){
  const pdf=await import('./pdf.mjs');
  pdf.GlobalWorkerOptions.workerSrc=new URL('./pdf.worker.mjs',import.meta.url).href;
  const task=pdf.getDocument({data:bytes,isEvalSupported:false,disableFontFace:true,useSystemFonts:false,enableXfa:false,stopAtErrors:true});
  try{
   const doc=await task.promise;
   if(doc.numPages>20)throw Error('Limite de 20 páginas. Cole o texto do currículo para analisar.');
   for(let n=1;n<=doc.numPages;n++){
    const pg=await doc.getPage(n);
    const content=await pg.getTextContent();
    let pagina='';
    for(const item of content.items)if(item.str!=null)pagina+=item.str+(item.hasEOL?'\n':' ');
    if(pagina.trim().length<30)avisos.push('Página '+n+' com pouco texto extraível. Verifique se é uma imagem.');
    texto+=pagina+'\n';pg.cleanup();
   }
  }finally{await task.destroy()}
 }else if(/\.docx$/i.test(file.name)){
  const {unzipSync,strFromU8}=await import('./fflate.mjs');
  const doc=unzipSync(bytes,{filter:f=>f.name==='word/document.xml'&&f.originalSize<=4000000})['word/document.xml'];
  if(!doc)throw Error('DOCX sem conteúdo legível ou muito extenso.');
  const xml=strFromU8(doc);
  if(/<!DOCTYPE/i.test(xml))throw Error('Documento incompatível.');
  const raiz=new DOMParser().parseFromString(xml,'application/xml');
  if(raiz.querySelector('parsererror'))throw Error('Documento inválido.');
  const nodes=(p,tag)=>Array.from(p.getElementsByTagNameNS('*',tag));
  if(nodes(raiz,'tbl').length)avisos.push('O DOCX contém tabelas. Confira se as experiências ficaram na ordem correta.');
  texto=nodes(raiz,'p').map(p=>nodes(p,'t').map(x=>x.textContent).join('')).join('\n');
  avisos.push('Somente o corpo do DOCX foi lido. Confira se os contatos estão fora de cabeçalhos e rodapés.');
 }else if(/\.txt$/i.test(file.name))texto=new TextDecoder().decode(bytes);
 else throw Error('Use PDF, DOCX ou TXT.');
 texto=texto.replace(/[ \t]+/g,' ').trim();
 if(!texto)throw Error('Nenhum texto extraído. Use um PDF com texto selecionável ou cole seu currículo.');
 if(texto.length>80000)throw Error('Texto muito longo. Cole o trecho relevante abaixo.');
 return {texto,avisos};
}
