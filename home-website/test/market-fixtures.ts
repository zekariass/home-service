import type { AddressSchema, City, Market, SubCity } from "@/lib/api/markets";

/* The contract's examples (markets.yaml), with obviously fake IDs. */

export const ethiopia: Market = {
  code: "ET",
  name: "Ethiopia",
  defaultCurrency: { code: "ETB", exponent: 2, name: "Ethiopian Birr" },
  languages: [
    { code: "am", name: "Amharic", script: "Ethi" },
    { code: "en", name: "English", script: "Latn" },
  ],
  timeZone: "Africa/Addis_Ababa",
} as Market;

export const cities: City[] = [
  {
    id: "01a2a257-e902-720c-ae6b-21560f08ddbf",
    name: "Addis Ababa",
    timeZone: "Africa/Addis_Ababa",
    names: [
      { language: "am", text: "አዲስ አበባ" },
      { language: "en", text: "Addis Ababa" },
    ],
  } as City,
];

export const subCities = new Map<string, SubCity[]>([
  [
    cities[0]!.id,
    [
      {
        id: "01a2a7ec-2203-7072-8f15-adc36221eb3e",
        name: "Bole",
        names: [
          { language: "am", text: "ቦሌ" },
          { language: "en", text: "Bole" },
        ],
      } as SubCity,
    ],
  ],
]);

const label = (en: string, am: string) => [
  { language: "am", text: am },
  { language: "en", text: en },
];

export const addressSchema: AddressSchema = {
  fields: [
    { key: "location", inputType: "LOCATION", required: true, maxLength: null, labels: label("Map pin", "የካርታ ምልክት") },
    { key: "city", inputType: "CITY", required: true, maxLength: null, labels: label("City", "ከተማ") },
    { key: "sub_city", inputType: "SUB_CITY", required: true, maxLength: null, labels: label("Sub-city", "ክፍለ ከተማ") },
    { key: "woreda", inputType: "TEXT", required: false, maxLength: 20, labels: label("Woreda", "ወረዳ") },
    { key: "house_number", inputType: "TEXT", required: false, maxLength: 20, labels: label("House number", "የቤት ቁጥር") },
    { key: "landmark", inputType: "TEXT", required: true, maxLength: 200, labels: label("Landmark", "መለያ ምልክት") },
  ],
} as AddressSchema;
