export declare const WEAR_ENGINE_P2P_MAX_BYTES: number;
export declare const STAGE_P2P_HARD_LIMIT_BYTES: number;
export declare const MAX_DIRECT_UTF8_BYTES: number;
export declare const MAX_ENVELOPE_UTF8_BYTES: number;
export declare const TARGET_SLICE_UTF8_BYTES: number;
export declare const MAX_REASSEMBLED_UTF8_BYTES: number;
export declare const MAX_CHUNKS_PER_MESSAGE: number;
export declare const MAX_INFLIGHT_ASSEMBLIES: number;
export declare const ASSEMBLY_TTL_MS: number;

export interface FrameAssemblerOptions {
  now?: () => number;
}

export interface FrameAssembler {
  accept(rawInput: string | Uint8Array, explicitNowMs?: number): string | null;
  inflightCount(): number;
  clear(): void;
}

export declare function utf8ByteLength(text: string): number;
export declare function encodeUtf8Bytes(text: string): Uint8Array;
export declare function decodeUtf8Bytes(bytes: Uint8Array | string): string;
export declare function sliceByUtf8Budget(text: string, maxSliceUtf8Bytes?: number): string[];
export declare function encodeOutboundFrames(text: string, explicitMsgId?: string): string[];
export declare function createFrameAssembler(options?: FrameAssemblerOptions): FrameAssembler;
