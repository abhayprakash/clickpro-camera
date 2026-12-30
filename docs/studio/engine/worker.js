import { processRgba, computeHistogram } from "./clickpro-engine.js";

self.onmessage = (event) => {
  const msg = event.data;
  if (!msg || msg.type !== "process") return;

  try {
    const inputRgba = new Uint8ClampedArray(msg.rgbaBuffer);
    const origHist = msg.computeHistograms ? computeHistogram(inputRgba) : null;
    const result = processRgba(inputRgba, msg.width, msg.height, msg.options || {});
    const procHist = msg.computeHistograms ? computeHistogram(result.data) : null;

    const outBuf = result.data.buffer;
    const transfer = [outBuf];
    if (origHist) {
      transfer.push(origHist.r.buffer, origHist.g.buffer, origHist.b.buffer, origHist.l.buffer);
    }
    if (procHist) {
      transfer.push(procHist.r.buffer, procHist.g.buffer, procHist.b.buffer, procHist.l.buffer);
    }

    self.postMessage(
      {
        type: "result",
        id: msg.id,
        width: result.width,
        height: result.height,
        rgbaBuffer: outBuf,
        autoControls: result.autoControls,
        report: result.report,
        origHist,
        procHist,
      },
      transfer
    );
  } catch (err) {
    self.postMessage({
      type: "error",
      id: msg.id,
      error: err instanceof Error ? err.message : String(err),
    });
  }
};
