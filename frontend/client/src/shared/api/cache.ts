import { QueryClient } from '@tanstack/vue-query'

export const queryClient = new QueryClient({ defaultOptions: { queries: { staleTime: 15_000, retry: 1, refetchOnWindowFocus: true }, mutations: { retry: false } } })
export const cartKey = (userId: number | undefined, generation: number) => ['private', userId, generation, 'cart'] as const
export const ordersKey = (userId: number | undefined, generation: number) => ['private', userId, generation, 'orders'] as const
export const completedOrdersKey = (userId: number | undefined, generation: number) => [...ordersKey(userId, generation), 'completed'] as const
export const placeReviewsKey = (userId: number | undefined, generation: number, placeId: number | null) => ['private', userId, generation, 'placeReviews', placeId] as const
export const favoritesKey = (userId: number | undefined, generation: number) => ['private', userId, generation, 'favorites'] as const
