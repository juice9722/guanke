'use strict';
const RequestDeadline = (() => {
  async function run(operation, milliseconds, message, parentSignal) {
    const controller = new AbortController();
    const cancel = () => controller.abort();
    let expired = false;
    if (parentSignal?.aborted) cancel();
    else parentSignal?.addEventListener('abort', cancel, { once: true });
    const timer = setTimeout(() => {
      expired = true;
      cancel();
    }, milliseconds);
    try {
      return await operation(controller.signal);
    } catch (error) {
      if (expired) throw new Error(message);
      throw error;
    } finally {
      clearTimeout(timer);
      parentSignal?.removeEventListener('abort', cancel);
    }
  }
  return { run };
})();
