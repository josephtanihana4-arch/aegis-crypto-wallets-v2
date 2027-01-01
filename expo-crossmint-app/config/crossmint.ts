import { Platform } from "react-native";

export type CrossmintEnvironment = "staging" | "production";

export type CrossmintChainKey =
  | "solanaDevnet"
  | "baseSepolia"
  | "stellarTestnet"
  | "solanaMainnet"
  | "baseMainnet"
  | "polygonMainnet";

export interface CrossmintChainOption {
  key: CrossmintChainKey;
  label: string;
  shortLabel: string;
  environment: CrossmintEnvironment;
  offrampChain: string;
  usdcTokenLocator: string;
  placeholderAddress: string;
  accentColor: string;
}

/**
 * Official Crossmint USDC token locators from Crossmint Onramp Docs.
 * Staging locators only work against staging.crossmint.com;
 * Production locators only work against www.crossmint.com.
 */
export const CROSSMINT_CHAINS: Record<CrossmintChainKey, CrossmintChainOption> = {
  solanaDevnet: {
    key: "solanaDevnet",
    label: "Solana Devnet",
    shortLabel: "SOL Devnet",
    environment: "staging",
    offrampChain: "solana",
    usdcTokenLocator: "solana:4zMMC9srt5Ri5X14GAgXhaHii3GnPAEERYPJgZJDncDU",
    placeholderAddress: "Solana devnet recipient address (Base58)",
    accentColor: "#16A34A",
  },
  baseSepolia: {
    key: "baseSepolia",
    label: "Base Sepolia",
    shortLabel: "Base Sepolia",
    environment: "staging",
    offrampChain: "base-sepolia",
    usdcTokenLocator: "base-sepolia:0x036CbD53842c5426634e7929541eC2318f3dCF7e",
    placeholderAddress: "0x... Base Sepolia EVM address",
    accentColor: "#2563EB",
  },
  stellarTestnet: {
    key: "stellarTestnet",
    label: "Stellar Testnet",
    shortLabel: "Stellar Test",
    environment: "staging",
    offrampChain: "stellar",
    usdcTokenLocator: "stellar:CBIELTK6YBZJU5UP2WWQEUCYKLPU6AUNZ2BQ4WWFEIE3USCIHMXQDAMA",
    placeholderAddress: "G... Stellar Testnet public key",
    accentColor: "#9333EA",
  },
  solanaMainnet: {
    key: "solanaMainnet",
    label: "Solana Mainnet",
    shortLabel: "Solana",
    environment: "production",
    offrampChain: "solana",
    usdcTokenLocator: "solana:EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v",
    placeholderAddress: "Solana mainnet wallet address (Base58)",
    accentColor: "#14F195",
  },
  baseMainnet: {
    key: "baseMainnet",
    label: "Base Mainnet",
    shortLabel: "Base",
    environment: "production",
    offrampChain: "base",
    usdcTokenLocator: "base:0x833589fCD6eDb6E08f4c7C32D4f71b54bdA02913",
    placeholderAddress: "0x... Base EVM wallet address",
    accentColor: "#0052FF",
  },
  polygonMainnet: {
    key: "polygonMainnet",
    label: "Polygon Mainnet",
    shortLabel: "Polygon",
    environment: "production",
    offrampChain: "polygon",
    usdcTokenLocator: "polygon:0x3c499c542cef5e3811e1192ce70d8cc03d5c3359",
    placeholderAddress: "0x... Polygon EVM wallet address",
    accentColor: "#8247E5",
  },
};

export const STAGING_CHAIN_KEYS: CrossmintChainKey[] = [
  "solanaDevnet",
  "baseSepolia",
  "stellarTestnet",
];

export const PRODUCTION_CHAIN_KEYS: CrossmintChainKey[] = [
  "solanaMainnet",
  "baseMainnet",
  "polygonMainnet",
];

export const SECURE_STORE_KEYS = {
  CLIENT_API_KEY: "aegis_crossmint_client_api_key",
  ORDER_API_URL: "aegis_crossmint_order_api_url",
} as const;

export function getDefaultOrderApiUrl(): string {
  const fromEnv = process.env.EXPO_PUBLIC_CROSSMINT_API_URL?.trim();
  if (fromEnv) {
    return fromEnv.replace(/\/+$/, "");
  }
  // Android emulator maps host loopback to 10.0.2.2; physical devices should set LAN IP or HTTPS URL.
  return Platform.OS === "android" ? "http://10.0.2.2:3000" : "http://127.0.0.1:3000";
}

export function getDefaultClientApiKey(): string {
  return (
    process.env.EXPO_PUBLIC_CROSSMINT_CLIENT_SIDE_API_KEY?.trim() ||
    process.env.EXPO_PUBLIC_CROSSMINT_API_KEY?.trim() ||
    ""
  );
}

export function detectEnvironmentFromClientKey(apiKey: string): CrossmintEnvironment {
  return apiKey.trim().startsWith("ck_production_") ? "production" : "staging";
}
